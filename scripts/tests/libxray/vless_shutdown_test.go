package outbound

import (
	"context"
	"errors"
	"testing"
	"testing/synctest"
	"time"

	"github.com/xtls/xray-core/common/net"
	"github.com/xtls/xray-core/common/protocol"
	"github.com/xtls/xray-core/common/session"
	"github.com/xtls/xray-core/transport"
	"github.com/xtls/xray-core/transport/internet"
	"github.com/xtls/xray-core/transport/internet/stat"
)

type failedDialer struct {
	internet.Dialer
	t *testing.T
}

func (d failedDialer) Dial(ctx context.Context, _ net.Destination) (stat.Connection, error) {
	if ctx.Err() != nil {
		d.t.Fatal("dial attempted after stop")
	}
	return nil, errors.New("connection refused")
}

func TestManagedStopInterruptsVlessBackoff(t *testing.T) {
	synctest.Test(t, func(t *testing.T) {
		target := net.TCPDestination(net.LocalHostIP, 443)
		handler := Handler{server: protocol.NewServerSpec(target, nil)}
		ctx, cancel := context.WithCancel(session.ContextWithOutbounds(t.Context(), []*session.Outbound{{Target: target}}))
		defer cancel()
		const stopAfter = 100 * time.Millisecond
		start := time.Now()
		time.AfterFunc(stopAfter, cancel)
		err := handler.Process(ctx, &transport.Link{}, failedDialer{t: t})
		if err == nil || ctx.Err() != context.Canceled || time.Since(start) != stopAfter {
			t.Fatalf("stop during dial backoff returned after %v: %v", time.Since(start), err)
		}
	})
}
