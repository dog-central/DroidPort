package main

import (
	"errors"
	"io"
	"net"
	"strings"
	"sync"
	"tailscale.com/tsnet"
)

type relayPair struct {
	public net.PacketConn
	local  *net.UDPConn
}

func (p *relayPair) Close() error { p.local.Close(); return p.public.Close() }

// Only forward ICE/DTLS datagrams between the authenticated browser's
// Tailnet IPv4 and the local libwebrtc socket selected by Android.
func bridge(n *tsnet.Server, peer, target string) (io.Closer, error) {
	dest, err := net.ResolveUDPAddr("udp4", target)
	if err != nil {
		return nil, err
	}
	if !localAddress(dest.IP) {
		return nil, errors.New("non-local ICE address")
	}
	local, err := net.DialUDP("udp4", nil, dest)
	if err != nil {
		return nil, err
	}
	ip, _ := n.TailscaleIPs()
	pub, err := n.ListenPacket("udp4", ip.String()+":8444")
	if err != nil {
		local.Close()
		return nil, err
	}
	p := &relayPair{pub, local}
	go forward(p, peer)
	return p, nil
}
func localAddress(ip net.IP) bool {
	return ip.String() == strings.Split(activeAddress, "/")[0]
}

var activeAddress string

func forward(p *relayPair, peer string) {
	var mu sync.Mutex
	var endpoint net.Addr
	go func() {
		buf := make([]byte, 65535)
		for {
			n, err := p.local.Read(buf)
			if err != nil {
				return
			}
			mu.Lock()
			dst := endpoint
			mu.Unlock()
			if dst != nil {
				p.public.WriteTo(buf[:n], dst)
			}
		}
	}()
	buf := make([]byte, 65535)
	for {
		n, src, err := p.public.ReadFrom(buf)
		if err != nil {
			return
		}
		host, _, _ := net.SplitHostPort(src.String())
		if host != peer {
			continue
		}
		mu.Lock()
		endpoint = src
		mu.Unlock()
		p.local.Write(buf[:n])
	}
}
