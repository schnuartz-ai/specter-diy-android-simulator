package main

import (
	"crypto/rand"
	"crypto/subtle"
	"encoding/binary"
	"encoding/hex"
	"fmt"
	"io"
	"log"
	"net"
	"os"
	"strings"
	"sync"
	"time"
)

func main() {
	if len(os.Args) != 2 || net.ParseIP(os.Args[1]).To4() == nil || !net.ParseIP(os.Args[1]).IsPrivate() {
		log.Fatal("Aufruf: Specter-USB-Bridge.exe <private IPv4-Adresse des USB-Tethering-Adapters>")
	}
	phoneListener, err := net.Listen("tcp4", net.JoinHostPort(os.Args[1], "8790"))
	if err != nil {
		log.Fatal(err)
	}
	defer phoneListener.Close()
	walletListener, err := net.Listen("tcp4", "127.0.0.1:8789")
	if err != nil {
		log.Fatal(err)
	}
	defer walletListener.Close()

	for {
		var salt [6]byte
		if _, err := rand.Read(salt[:]); err != nil {
			log.Fatal(err)
		}
		code := hex.EncodeToString(salt[:])
		fmt.Printf("Android → SD und Kabel → Kabelverbindung herstellen\nPC-Adresse: %s\nCode: %s\n", os.Args[1], code)
		phone, err := acceptPhone(phoneListener, code)
		if err != nil {
			log.Fatal(err)
		}
		fmt.Println("Handy verbunden. Wallet an 127.0.0.1:8789 verbinden.")
		serveWallets(phone, walletListener.(*net.TCPListener))
		phone.Close()
		fmt.Println("Kabelverbindung beendet.")
	}
}

func acceptPhone(listener net.Listener, code string) (net.Conn, error) {
	want := []byte(strings.TrimSpace(code) + "\n")
	for {
		phone, err := listener.Accept()
		if err != nil {
			return nil, err
		}
		phone.SetDeadline(time.Now().Add(5 * time.Second))
		reply := make([]byte, len(want))
		if _, err := io.ReadFull(phone, reply); err == nil && subtle.ConstantTimeCompare(want, reply) == 1 {
			if _, err := phone.Write([]byte{1}); err == nil {
				phone.SetDeadline(time.Time{})
				return phone, nil
			}
		}
		phone.Close()
	}
}

func serveWallets(phone net.Conn, listener *net.TCPListener) {
	var lock sync.Mutex
	var wallet net.Conn
	done := make(chan struct{})
	go func() {
		defer func() {
			lock.Lock()
			defer lock.Unlock()
			close(done)
			if wallet != nil {
				wallet.Close()
			}
		}()
		var size uint32
		buffer := make([]byte, 16384)
		for {
			if binary.Read(phone, binary.BigEndian, &size) != nil || size > uint32(len(buffer)) {
				return
			}
			if _, err := io.ReadFull(phone, buffer[:size]); err != nil {
				return
			}
			lock.Lock()
			current := wallet
			lock.Unlock()
			if current != nil {
				current.SetWriteDeadline(time.Now().Add(5 * time.Second))
				if _, err := current.Write(buffer[:size]); err != nil {
					current.Close()
				}
			}
		}
	}()
	for {
		select {
		case <-done:
			return
		default:
		}
		listener.SetDeadline(time.Now().Add(time.Second))
		client, err := listener.Accept()
		if err != nil {
			if timeout, ok := err.(net.Error); ok && timeout.Timeout() {
				continue
			}
			return
		}
		lock.Lock()
		select {
		case <-done:
			lock.Unlock()
			client.Close()
			return
		default:
			wallet = client
		}
		lock.Unlock()
		buffer := make([]byte, 8192)
		for {
			count, readErr := client.Read(buffer)
			if count > 0 && sendFrame(phone, buffer[:count]) != nil {
				client.Close()
				return
			}
			if readErr != nil {
				break
			}
		}
		client.Close()
		lock.Lock()
		wallet = nil
		lock.Unlock()
		if sendFrame(phone, nil) != nil {
			return
		}
	}
}

func sendFrame(phone net.Conn, data []byte) error {
	phone.SetWriteDeadline(time.Now().Add(5 * time.Second))
	if err := binary.Write(phone, binary.BigEndian, uint32(len(data))); err != nil {
		return err
	}
	if len(data) == 0 {
		return nil
	}
	_, err := phone.Write(data)
	return err
}
