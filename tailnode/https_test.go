package main

import (
	"context"
	"crypto/tls"
	"crypto/x509"
	"encoding/pem"
	"net/http/httptest"
	"tailscale.com/ipn/ipnlocal"
	"testing"
	"time"
)

type testSource struct {
	pair  *ipnlocal.TLSCertKeyPair
	calls int
}

func (s *testSource) GetCertPEM(_ context.Context, host string) (*ipnlocal.TLSCertKeyPair, error) {
	s.calls++
	return s.pair, nil
}
func TestNodeTLS(t *testing.T) {
	srv := httptest.NewTLSServer(nil)
	defer srv.Close()
	cert := srv.Certificate()
	key, err := x509.MarshalPKCS8PrivateKey(srv.TLS.Certificates[0].PrivateKey)
	if err != nil {
		t.Fatal(err)
	}
	src := &testSource{pair: &ipnlocal.TLSCertKeyPair{
		CertPEM: pem.EncodeToMemory(&pem.Block{Type: "CERTIFICATE", Bytes: cert.Raw}),
		KeyPEM:  pem.EncodeToMemory(&pem.Block{Type: "PRIVATE KEY", Bytes: key}),
	}}
	host := cert.DNSNames[0]
	cfg := (&nodeTLS{source: src}).config(host)
	roots := x509.NewCertPool()
	roots.AddCert(cert)
	ctx, cancel := context.WithTimeout(context.Background(), 4*time.Second)
	defer cancel()
	if err := checkTLS(ctx, cfg, &tls.Config{ServerName: host, RootCAs: roots}); err != nil {
		t.Fatal(err)
	}
	if err := checkTLS(ctx, cfg, &tls.Config{ServerName: "other.invalid", RootCAs: roots}); err == nil || src.calls != 1 {
		t.Fatal("foreign SNI was not rejected before issuance")
	}
	if err := checkTLS(ctx, cfg, &tls.Config{ServerName: host, RootCAs: x509.NewCertPool()}); err == nil {
		t.Fatal("accepted untrusted certificate")
	}
}
