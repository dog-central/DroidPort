package main

import (
	"context"
	"crypto/x509"
	"encoding/json"
	"io"
	"net"
	"net/http/httptest"
	"testing"
	"time"
)

func TestIdleOnlyServesWaitingPage(t *testing.T) {
	standby.Store(true)
	defer standby.Store(false)
	for _, path := range []string{"/", "/auth", "/offer", "/login", "/health"} {
		r := httptest.NewRequest("GET", "https://100.64.1.2:8443"+path, nil)
		w := httptest.NewRecorder()
		portal(w, r)
		if path == "/" {
			if w.Code != 200 {
				t.Fatal(w.Code)
			}
		} else if w.Code != 404 {
			t.Fatal(path, w.Code)
		}
	}
}

func TestWakeStandbyBoundary(t *testing.T) {
	standby.Store(true)
	defer standby.Store(false)
	defer wakeEnabled.Store(false)
	for _, tc := range []struct {
		method, path string
		enabled      bool
		code         int
	}{
		{"POST", "/wake", false, 404},
		{"GET", "/wake", true, 404},
		{"POST", "/wake", true, 403},
		{"POST", "/login", true, 404},
		{"POST", "/offer", true, 404},
		{"GET", "/client.js", true, 404},
	} {
		wakeEnabled.Store(tc.enabled)
		req := httptest.NewRequest(tc.method, "https://100.64.1.5:8443"+tc.path, nil)
		req.Header.Set("Origin", "https://other.invalid")
		req.Header.Set("X-DroidPort", "1")
		rec := httptest.NewRecorder()
		portal(rec, req)
		if rec.Code != tc.code {
			t.Fatalf("%v got %d", tc, rec.Code)
		}
	}
}

func TestBrowserReply(t *testing.T) {
	reader, writer := io.Pipe()
	original := out
	out = json.NewEncoder(writer)
	serving.Store(true)
	defer func() {
		serving.Store(false)
		out = original
		reader.Close()
		writer.Close()
	}()
	decoder := json.NewDecoder(reader)
	for _, path := range []string{"/", "/client.js", "/auth", "/login", "/offer", "/wake", "/wake.js"} {
		if path == "/wake" || path == "/wake.js" {
			serving.Store(false)
			standby.Store(true)
			wakeEnabled.Store(true)
			defer standby.Store(false)
			defer wakeEnabled.Store(false)
		}
		method := "GET"
		if path == "/login" || path == "/offer" || path == "/wake" {
			method = "POST"
		}
		ctx, cancel := context.WithTimeout(context.Background(), 2*time.Second)
		req := httptest.NewRequest(method, "https://100.64.0.1:8443"+path, nil).WithContext(ctx)
		req.RemoteAddr = "100.64.0.2:55555"
		req.Header.Set("Origin", "https://100.64.0.1:8443")
		req.Header.Set("X-DroidPort", "1")
		rec := httptest.NewRecorder()
		done := make(chan struct{})
		go func() { defer close(done); portal(rec, req) }()
		var event struct {
			Id   int64
			Path string
		}
		if err := decoder.Decode(&event); err != nil || event.Path != path {
			t.Fatal(err)
		}
		payload, _ := json.Marshal(map[string]any{"op": "reply", "id": event.Id, "status": 200, "body": "ok"})
		var reply command
		if err := json.Unmarshal(payload, &reply); err != nil {
			t.Fatal(err)
		}
		ch, ok := pending(reply)
		if ok {
			ch <- reply
		} else {
			cancel()
		}
		<-done
		cancel()
		if !ok || rec.Code != 200 || rec.Body.String() != "ok" {
			t.Fatalf("%s: missing response for request %d", path, event.Id)
		}
		if _, ok := pending(reply); ok {
			t.Fatal("stale reply")
		}
	}
}

func TestCertificate(t *testing.T) {
	cert, sha, err := certificate("100.64.1.5")
	if err != nil || len(sha) != 64 {
		t.Fatal(err)
	}
	leaf, err := x509.ParseCertificate(cert.Certificate[0])
	if err != nil || leaf.VerifyHostname("100.64.1.5") != nil {
		t.Fatal("invalid SAN")
	}
}

func TestOriginAndSharing(t *testing.T) {
	for _, enabled := range []bool{false, true} {
		serving.Store(enabled)
		req := httptest.NewRequest("POST", "https://100.64.1.5:8443/login", nil)
		req.Header.Set("Origin", "https://other.invalid")
		req.Header.Set("X-DroidPort", "1")
		rec := httptest.NewRecorder()
		portal(rec, req)
		if rec.Code != 403 && rec.Code != 404 {
			t.Fatalf("accepted invalid origin %d", rec.Code)
		}
	}
	serving.Store(false)
}

func TestAuthenticatedUDPRelay(t *testing.T) {
	bind := func(ip string) *net.UDPConn {
		c, err := net.ListenUDP("udp4", &net.UDPAddr{IP: net.ParseIP(ip)})
		if err != nil {
			t.Fatal(err)
		}
		t.Cleanup(func() { c.Close() })
		c.SetReadDeadline(time.Now().Add(3 * time.Second))
		return c
	}
	browser, wrong, device, public := bind("127.0.0.1"), bind("127.0.0.2"), bind("127.0.0.1"), bind("127.0.0.1")
	local, err := net.DialUDP("udp4", nil, device.LocalAddr().(*net.UDPAddr))
	if err != nil {
		t.Fatal(err)
	}
	defer local.Close()
	go forward(&relayPair{public, local}, "127.0.0.1")
	wrong.WriteTo([]byte("wrong"), public.LocalAddr())
	browser.WriteTo([]byte("ice"), public.LocalAddr())
	buf := make([]byte, 128)
	n, addr, err := device.ReadFrom(buf)
	if err != nil || string(buf[:n]) != "ice" {
		t.Fatalf("inbound %q %v", buf[:n], err)
	}
	device.WriteTo([]byte("video"), addr)
	n, _, err = browser.ReadFrom(buf)
	if err != nil || string(buf[:n]) != "video" {
		t.Fatalf("outbound %q %v", buf[:n], err)
	}
}
