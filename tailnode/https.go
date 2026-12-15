package main

import (
	"context"
	"crypto/tls"
	"errors"
	"fmt"
	"net"
	"strings"

	"tailscale.com/ipn/ipnext"
	"tailscale.com/ipn/ipnlocal"
	"tailscale.com/types/logger"
)

// tsnet.ListenTLS calls the LocalAPI cert endpoint, which is absent on Android.
// One backend per process. Obtain its ACME method during initialization, but
// invoke it only after startup outside extension callbacks and backend locks.
type certSource interface {
	GetCertPEM(context.Context, string) (*ipnlocal.TLSCertKeyPair, error)
}

type nodeTLS struct{ source certSource }

func (n *nodeTLS) register() {
	ipnext.RegisterExtension(n.Name(), func(_ logger.Logf, backend ipnext.SafeBackend) (ipnext.Extension, error) {
		n.source, _ = backend.(certSource)
		return n, nil
	})
}
func (*nodeTLS) Name() string           { return "droidport-https" }
func (*nodeTLS) Init(ipnext.Host) error { return nil }
func (*nodeTLS) Shutdown() error        { return nil }

func (n *nodeTLS) config(host string) *tls.Config {
	return &tls.Config{MinVersion: tls.VersionTLS12, GetCertificate: func(hello *tls.ClientHelloInfo) (*tls.Certificate, error) {
		if host == "" || !strings.EqualFold(host, hello.ServerName) {
			return nil, errors.New("unexpected HTTPS hostname")
		}
		if n.source == nil {
			return nil, errors.New("인증서 서비스 없음")
		}
		pair, err := n.source.GetCertPEM(hello.Context(), host)
		if err != nil {
			// Keep provider messages, identifiers and private material out of logs.
			switch msg := strings.ToLower(err.Error()); {
			case strings.Contains(msg, "rate limit"), strings.Contains(msg, "ratelimited"):
				return nil, errors.New("인증서 발급 한도 초과")
			case strings.Contains(msg, "x509"):
				return nil, errors.New("인증 기관 신뢰 확인 실패")
			case strings.Contains(msg, "dns"), strings.Contains(msg, "lookup"):
				return nil, errors.New("인증서 DNS 확인 실패")
			default:
				return nil, fmt.Errorf("인증서 발급 실패 (%T)", err)
			}
		}
		cert, err := tls.X509KeyPair(pair.CertPEM, pair.KeyPEM)
		return &cert, err
	}}
}

// Exercise the exact server certificate callback and verify the chain, name
// and validity against Android's roots before advertising a QR URL.
func checkTLS(ctx context.Context, cfg *tls.Config, client *tls.Config) error {
	a, b := net.Pipe()
	defer a.Close()
	defer b.Close()
	done := make(chan error, 1)
	go func() {
		done <- tls.Server(a, cfg).HandshakeContext(ctx)
		a.Close()
	}()
	err := tls.Client(b, client).HandshakeContext(ctx)
	b.Close()
	if serverErr := <-done; serverErr != nil && err != nil {
		return serverErr
	}
	return err
}
