use std::sync::Arc;
use std::sync::atomic::Ordering;

use ripdpi_quality::QualitySample;
use ripdpi_tunnel_core::{Stats, TcpConnectObservation};

use super::TunnelTelemetryState;

impl TunnelTelemetryState {
    pub(crate) fn mark_started(&self, config: &ripdpi_tunnel_config::Config) {
        let upstream = upstream_label(config);
        self.running.store(true, Ordering::SeqCst);
        self.total_sessions.fetch_add(1, Ordering::Relaxed);
        self.upstream_address.store(Some(Arc::new(upstream.clone())));
        self.push_event("tunnel", "info", format!("tunnel started upstream={upstream}"));
        if config.mapdns.as_ref().is_some_and(|mapdns| mapdns.route_dns_through_socks5) {
            self.mark_relay_dns_route("socks5", true);
        }
    }

    pub(crate) fn observe_stats(&self, stats: &Stats) {
        let dns_histogram = self.dns_histogram.clone();
        stats.callbacks.set_dns_latency_observer(Arc::new(move |ms| dns_histogram.record(ms)));

        let quality_window = self.quality_window.clone();
        stats.callbacks.set_quality_observer(Arc::new(move |obs: TcpConnectObservation| {
            quality_window.record(QualitySample { rtt_ms: obs.rtt_ms, succeeded: obs.succeeded, loss_pct: 0.0 });
        }));

        let quality_window_for_loss = self.quality_window.clone();
        stats.callbacks.set_loss_observer(Arc::new(move |loss_pct| {
            quality_window_for_loss.record_loss(loss_pct);
        }));
    }

    pub(crate) fn mark_stopped(&self) {
        self.running.store(false, Ordering::SeqCst);
        self.push_event("tunnel", "info", "tunnel stopped".to_string());
    }

    pub(crate) fn record_error(&self, error: String) {
        self.total_errors.fetch_add(1, Ordering::Relaxed);
        self.last_error.store(Some(Arc::new(error.clone())));
        self.push_event("tunnel", "warn", format!("tunnel error: {error}"));
    }

    fn mark_relay_dns_route(&self, route: &str, fail_closed: bool) {
        self.relay_dns_route.store(Some(Arc::new(route.to_string())));
        self.relay_dns_fail_closed.store(fail_closed, Ordering::Relaxed);
        self.push_event_kind(
            "tunnel",
            "info",
            "relay_dns_route",
            format!("relay DNS route={route} fail_closed={fail_closed}"),
        );
    }
}

fn upstream_label(config: &ripdpi_tunnel_config::Config) -> String {
    if config.socks5.unix_path.is_some() {
        "unix".to_string()
    } else {
        format!("{}:{}", config.socks5.address, config.socks5.port)
    }
}

#[cfg(test)]
mod tests {
    use std::str::FromStr;

    use super::upstream_label;

    #[test]
    fn upstream_label_names_the_unix_form_without_its_path() {
        let tcp =
            ripdpi_tunnel_config::Config::from_str("schemaVersion: 2\nsocks5:\n  port: 1080\n  address: 127.0.0.1\n")
                .expect("tcp config");
        let unix = ripdpi_tunnel_config::Config::from_str("schemaVersion: 2\nsocks5:\n  unix-path: /data/px-0123\n")
            .expect("unix config");

        assert_eq!(upstream_label(&tcp), "127.0.0.1:1080");
        assert_eq!(upstream_label(&unix), "unix");
    }
}
