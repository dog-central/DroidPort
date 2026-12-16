package main

import (
	"bufio"
	"context"
	"crypto/ecdsa"
	"crypto/elliptic"
	"crypto/rand"
	"crypto/sha256"
	"crypto/tls"
	"crypto/x509"
	"encoding/json"
	"fmt"
	"io"
	"log"
	"math/big"
	"net"
	"net/http"
	"os"
	"strings"
	"sync"
	"sync/atomic"
	"time"

	"tailscale.com/net/netmon"
	"tailscale.com/tsnet"
)

type command struct {
	Op, Dns, Name, Address, Peer, Target, Body, Type string
	Id                                               int64
	Status                                           int
}

var out = json.NewEncoder(os.Stdout)
var lock sync.Mutex

func emit(v any)                { lock.Lock(); defer lock.Unlock(); out.Encode(v) }
func status(kind, value string) { emit(map[string]string{"event": kind, "value": value}) }

var sequence atomic.Int64
var waiting sync.Map
var serving atomic.Bool
var standby atomic.Bool
var wakeEnabled atomic.Bool

func pending(c command) (chan command, bool) {
	value, ok := waiting.Load(c.Id)
	if !ok {
		return nil, false
	}
	return value.(chan command), true
}

// The Android process owns the session. No local TCP control port is exposed.
func portal(w http.ResponseWriter, r *http.Request) {
	if !serving.Load() {
		// No login or signaling while MediaProjection is stopped.
		wakePage := standby.Load() && wakeEnabled.Load() &&
			((r.Method == "GET" && (r.URL.Path == "/" || r.URL.Path == "/wake.js" || r.URL.Path == "/style.css")) ||
				(r.Method == "POST" && r.URL.Path == "/wake"))
		if !wakePage {
			if standby.Load() && r.Method == "GET" && r.URL.Path == "/" {
				w.Header().Set("Content-Type", "text/html; charset=utf-8")
				w.Header().Set("Cache-Control", "no-store")
				w.Header().Set("Content-Security-Policy", "default-src 'none'; frame-ancestors 'none'")
				io.WriteString(w, `<!doctype html><html lang="ko"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><meta http-equiv="refresh" content="15"><title>DroidPort</title><h1>DroidPort</h1><p>Tailnet 연결됨 · 화면 공유 대기 중</p><p>Galaxy에서 화면 공유를 승인하면 로그인 화면이 열립니다.</p></html>`)
				return
			}
			http.NotFound(w, r)
			return
		}
	}
	remote, _, err := net.SplitHostPort(r.RemoteAddr)
	if err != nil || net.ParseIP(remote).To4() == nil {
		http.Error(w, "IPv4", 403)
		return
	}
	if r.Method != "GET" && (r.Method != "POST" || r.Header.Get("Origin") != "https://"+r.Host || r.Header.Get("X-DroidPort") != "1") {
		http.Error(w, "Forbidden", 403)
		return
	}
	body, err := io.ReadAll(http.MaxBytesReader(w, r.Body, 65536))
	if err != nil {
		http.Error(w, "Too large", 413)
		return
	}
	id := sequence.Add(1)
	ch := make(chan command, 1)
	waiting.Store(id, ch)
	defer waiting.Delete(id)
	emit(map[string]any{"event": "http", "id": id, "method": r.Method, "path": r.URL.Path, "remote": remote, "auth": r.Header.Get("Authorization"), "body": string(body)})
	select {
	case c := <-ch:
		w.Header().Set("Cache-Control", "no-store")
		w.Header().Set("Content-Security-Policy", "default-src 'self'; frame-ancestors 'none'; object-src 'none'; base-uri 'none'")
		w.Header().Set("X-Content-Type-Options", "nosniff")
		w.Header().Set("Content-Type", c.Type+"; charset=utf-8")
		w.WriteHeader(c.Status)
		io.WriteString(w, c.Body)
	case <-r.Context().Done():
	case <-time.After(35 * time.Second):
		http.Error(w, "Timeout", 504)
	}
}

func certificate(ip string) (tls.Certificate, string, error) {
	key, err := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	if err != nil {
		return tls.Certificate{}, "", err
	}
	t := &x509.Certificate{SerialNumber: big.NewInt(time.Now().UnixNano()), NotBefore: time.Now().Add(-time.Hour), NotAfter: time.Now().Add(24 * time.Hour), IPAddresses: []net.IP{net.ParseIP(ip)}, KeyUsage: x509.KeyUsageDigitalSignature, ExtKeyUsage: []x509.ExtKeyUsage{x509.ExtKeyUsageServerAuth}}
	der, err := x509.CreateCertificate(rand.Reader, t, t, &key.PublicKey, key)
	return tls.Certificate{Certificate: [][]byte{der}, PrivateKey: key}, fmt.Sprintf("%X", sha256.Sum256(der)), err
}

func main() {
	log.SetOutput(io.Discard)
	var https nodeTLS
	https.register()
	scanner := bufio.NewScanner(os.Stdin)
	scanner.Buffer(make([]byte, 4096), 1024*1024)
	var init command
	if !scanner.Scan() || json.Unmarshal(scanner.Bytes(), &init) != nil {
		return
	}
	addr, network, err := net.ParseCIDR(init.Address)
	if err != nil {
		status("error", "Network address unavailable")
		return
	}
	network.IP = addr
	activeAddress = init.Address
	netmon.RegisterInterfaceGetter(func() ([]netmon.Interface, error) {
		return []netmon.Interface{{Interface: &net.Interface{Name: init.Name, Index: 1, MTU: 1500, Flags: net.FlagUp | net.FlagRunning | net.FlagMulticast}, AltAddrs: []net.Addr{network}}}, nil
	})
	if net.ParseIP(init.Dns) != nil {
		net.DefaultResolver = &net.Resolver{PreferGo: true, Dial: func(ctx context.Context, network, unused string) (net.Conn, error) {
			var d net.Dialer
			return d.DialContext(ctx, network, net.JoinHostPort(init.Dns, "53"))
		}}
	}
	node := &tsnet.Server{Dir: os.Args[1], Hostname: "droidport", Logf: func(string, ...any) {}, UserLogf: func(string, ...any) {}}
	defer node.Close()
	go func() {
		var relay io.Closer
		var awaiting *command
		for scanner.Scan() {
			var c command
			if json.Unmarshal(scanner.Bytes(), &c) != nil {
				continue
			}
			switch c.Op {
			case "idle", "wakeidle":
				wakeEnabled.Store(c.Op == "wakeidle")
				standby.Store(true)
			case "noidle":
				wakeEnabled.Store(false)
				standby.Store(false)
			case "start":
				serving.Store(true)
			case "stop":
				serving.Store(false)
				awaiting = nil
				if relay != nil {
					relay.Close()
					relay = nil
				}
			case "relay-ready":
				if awaiting == nil || c.Id != awaiting.Id {
					continue
				}
				if channel, ok := pending(*awaiting); ok && serving.Load() {
					if c.Status != 200 {
						awaiting.Status = 503
						awaiting.Body = "WebRTC relay registration failed"
					}
					channel <- *awaiting
				}
				awaiting = nil
			case "reply":
				if channel, ok := pending(c); ok {
					if c.Target != "" && serving.Load() {
						if awaiting != nil {
							if _, live := pending(*awaiting); live {
								c.Status, c.Body = 409, "Negotiation in progress"
								channel <- c
								continue
							}
						}
						if relay != nil {
							relay.Close()
							relay = nil
						}
						var err error
						relay, err = bridge(node, c.Peer, c.Target)
						if err != nil {
							c.Status = 503
							c.Body = "WebRTC UDP unavailable"
						} else {
							awaiting = &c
							emit(map[string]any{"event": "relay", "id": c.Id, "port": relay.(*relayPair).local.LocalAddr().(*net.UDPAddr).Port})
							continue
						}
					}
					channel <- c
				}
			}
		}
		os.Exit(0)
	}()
	client, err := node.LocalClient()
	if err != nil {
		status("error", err.Error())
		return
	}
	var last string
	for {
		ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
		st, err := client.StatusWithoutPeers(ctx)
		cancel()
		if err == nil && st.AuthURL != "" && st.AuthURL != last {
			last = st.AuthURL
			status("login", last)
		}
		if err == nil && st.BackendState == "Running" {
			ip, _ := node.TailscaleIPs()
			if ip.Is4() {
				host := ip.String()
				var ln net.Listener
				var fingerprint string
				magicDNS := st.CurrentTailnet != nil && st.CurrentTailnet.MagicDNSEnabled
				hasCertDomain := len(st.CertDomains) > 0
				if hasCertDomain && magicDNS {
					host = st.CertDomains[0]
					status("tls", "HTTPS 인증서 발급 및 검증 중…")
					cfg := https.config(host)
					ctx, cancel := context.WithTimeout(context.Background(), 90*time.Second)
					err = checkTLS(ctx, cfg, &tls.Config{ServerName: host, MinVersion: tls.VersionTLS12})
					cancel()
					if err != nil {
						status("error", "HTTPS 준비 실패 · "+err.Error())
						return
					}
					ln, err = node.Listen("tcp", ":8443")
					if err == nil {
						ln = tls.NewListener(ln, cfg)
					}
				} else {
					var cert tls.Certificate
					cert, fingerprint, err = certificate(host)
					if err == nil {
						ln, err = node.Listen("tcp4", ":8443")
					}
					if err == nil {
						ln = tls.NewListener(ln, &tls.Config{MinVersion: tls.VersionTLS12, Certificates: []tls.Certificate{cert}})
					}
				}
				if err != nil {
					status("error", err.Error())
					return
				}
				emit(map[string]any{
					"event": "ready", "ip": ip.String(), "host": host, "fingerprint": fingerprint,
					"tailnetKnown": st.CurrentTailnet != nil, "magicDNS": magicDNS, "hasCertDomain": hasCertDomain,
				})
				server := &http.Server{Handler: http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
					if !strings.EqualFold(r.Host, host+":8443") {
						http.Error(w, "Host", 403)
						return
					}
					portal(w, r)
				}), ReadHeaderTimeout: 8 * time.Second, ReadTimeout: 12 * time.Second, WriteTimeout: 45 * time.Second, IdleTimeout: 20 * time.Second, MaxHeaderBytes: 16384}
				go func() {
					if server.Serve(ln) != nil {
						status("error", "HTTPS listener closed")
						os.Exit(1)
					}
				}()
				for {
					time.Sleep(5 * time.Second)
					ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
					check, err := client.StatusWithoutPeers(ctx)
					cancel()
					if err != nil || check.BackendState != "Running" {
						status("error", "Tailnet disconnected")
						return
					}
					status("healthy", "")
				}
			}
		}
		time.Sleep(time.Second)
	}
}
