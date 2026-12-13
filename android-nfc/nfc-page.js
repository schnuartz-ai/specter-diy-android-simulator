const pane = document.querySelector('[data-device=diy]');
const frame = pane.querySelector('iframe');
const state = pane.querySelector('.device-status');
let port;
let cardPresent = false;
let ready = false;
const requests = new Map();
let usbEnabled = false;
let usbConnected = false;
let sdSnapshotId;
const maxFileSize = 1024 * 1024;

function command(type, fields = {}) {
  send({type: 'peripheral-command', command: {type, ...fields}});
}

function native(type, fields = {}) {
  port?.postMessage(JSON.stringify({type, ...fields}));
}

function encode(bytes) {
  let binary = '';
  for (let i = 0; i < bytes.length; i += 8192) {
    binary += String.fromCharCode(...bytes.subarray(i, i + 8192));
  }
  return btoa(binary);
}

function decode(base64) {
  return Uint8Array.from(atob(base64), char => char.charCodeAt(0));
}

function send(message) {
  frame.contentWindow.postMessage(message, location.origin);
}

function present() {
  if (ready) send({ type: 'peripheral-command', command: {
    type: 'nfc-select', media: cardPresent ? 'android' : null,
  } });
}

addEventListener('message', event => {
  if (event.source === frame.contentWindow && event.origin === location.origin) {
    const data = event.data;
    const isPreviewBuild = data?.build === '/builds/sandman21vs/specter-diy/a66950489d9e5052b964a497c2cc7e66b3e66190/';
    if (data?.type === 'simulator-running') {
      ready = isPreviewBuild;
      if (cardPresent) present();
      native('simulator-ready', {ready});
    } else if (['simulator-restarting', 'simulator-error', 'child-awaiting-peripherals'].includes(data?.type)) {
      ready = false;
      requests.clear();
      usbEnabled = false;
      usbConnected = false;
      native('simulator-ready', {ready: false});
      native('usb-ready', {enabled: false});
    } else if (ready && data?.type === 'simulator-usb-state') {
      usbEnabled = data.enabled === true;
      if (!usbEnabled) usbConnected = false;
      native('usb-ready', {enabled: usbEnabled});
    } else if (ready && usbEnabled && usbConnected && data?.type === 'simulator-usb-output') {
      native('usb-output', {data: encode(new Uint8Array(data.bytes))});
    } else if (data?.type === 'android-media-error') {
      native('media-status', {message: data.message});
    } else if (data?.type === 'android-sd-imported') {
      native('media-status', {message: data.name + ' liegt auf der Simulator-SD-Karte.'});
    } else if (data?.type === 'peripherals-snapshot' && data.requestId === sdSnapshotId) {
      sdSnapshotId = undefined;
      const files = data.files.filter(file =>
        /^sd\/[^/]+\.psbt$/i.test(file.path) && file.bytes.byteLength <= maxFileSize);
      native('sd-files', {files: files.map(file => ({
        name: file.path.slice(3), data: encode(new Uint8Array(file.bytes)),
      }))});
    } else if (port && ready && cardPresent && isPreviewBuild && data?.type === 'nfc-native-request') {
      const request = crypto.randomUUID();
      requests.clear();
      requests.set(request, data.id);
      port.postMessage(JSON.stringify({ type: 'apdu', request, hex: data.hex }));
    } else if (data?.type === 'nfc-native-request') {
      send({ type: 'nfc-native-reply', id: data.id, hex: '' });
    }
    return;
  }
  if (event.source !== null || event.data !== 'specter-android-nfc-v1' || event.ports.length !== 1) return;
  port?.close();
  port = event.ports[0];
  port.onmessage = ({ data }) => {
    let reply;
    try { reply = JSON.parse(data); } catch { return; }
    if (reply.type === 'sd-import' && ready &&
        /^[^/\\\u0000-\u001f]{1,200}\.psbt$/i.test(reply.name) &&
        typeof reply.data === 'string' && reply.data.length <= Math.ceil(maxFileSize / 3) * 4) {
      const bytes = decode(reply.data);
      if (bytes.length && bytes.length <= maxFileSize) command('android-sd-import', {name: reply.name, bytes});
      else native('media-status', {message: 'Die PSBT-Datei ist leer oder zu groß.'});
    } else if (reply.type === 'sd-export' && ready) {
      sdSnapshotId = crypto.randomUUID();
      send({type: 'peripherals-export', requestId: sdSnapshotId});
    } else if (reply.type === 'usb-connected' && ready && usbEnabled) {
      usbConnected = true;
    } else if (reply.type === 'usb-data' && ready && usbEnabled && usbConnected) {
      if (reply.data) command('usb-data', {bytes: decode(reply.data)});
      else command('usb-disconnect');
    } else if (reply.type === 'usb-disconnect') {
      usbConnected = false;
      if (ready) command('usb-disconnect');
    } else if (reply.type === 'presence') {
      cardPresent = reply.present === true;
      present();
    } else if (reply.type === 'apdu' && requests.has(reply.request)) {
      send({ type: 'nfc-native-reply', id: requests.get(reply.request), hex: reply.hex });
      requests.delete(reply.request);
    }
  };
  if (state.textContent.startsWith('Running locally')) {
    frame.contentWindow.postMessage({ type: 'gallery-parent-ready' }, location.origin);
  }
  native('ready');
  native('simulator-ready', {ready});
  native('usb-ready', {enabled: usbEnabled});
});
window.specterAndroidNfcReady = true;

