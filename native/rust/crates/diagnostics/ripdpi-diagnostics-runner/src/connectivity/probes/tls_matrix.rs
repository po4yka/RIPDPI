use ripdpi_diagnostics_contracts::util::{active_scan_io_deadline, with_scan_io_deadline};
use ripdpi_diagnostics_contracts::{ProbeResult, TlsHopComparisonConfig};
use ripdpi_diagnostics_tls::tls::{
    ProbeStreamFailureStage, ProbeStreamOptions, open_probe_stream_targets_with_options_and_abort,
};
use ripdpi_diagnostics_transport::transport::{TargetAddress, TransportConfig, direct_transport};
use std::net::IpAddr;
use std::sync::atomic::{AtomicBool, Ordering};
use std::time::{Duration, Instant};

pub(in crate::connectivity) fn run(
    config: &TlsHopComparisonConfig,
    second: &str,
    transport: &TransportConfig,
    raw_path: bool,
    cancel: &AtomicBool,
) -> ProbeResult {
    let mut cells = ["NOT_RUN"; 4];
    let status = if !raw_path || !matches!(transport, TransportConfig::Direct { .. }) {
        "UNSUPPORTED"
    } else if config.validate().is_err() {
        "INCONCLUSIVE"
    } else if let (Ok(first), Ok(second)) = (config.host.parse(), second.parse()) {
        measure(
            TlsHopComparisonConfig::PORT,
            [first, second],
            [&config.control_sni, &config.test_sni],
            cancel,
            &mut cells,
        )
    } else {
        "INCONCLUSIVE"
    };
    ProbeResult {
        probe_type: "tls_hop_comparison".into(),
        target: "TLS address/name matrix".into(),
        outcome: outcome(status).into(),
        details: config.matrix_details(second, status, cells),
    }
}

fn measure(
    port: u16,
    addresses: [IpAddr; 2],
    names: [&str; 2],
    cancel: &AtomicBool,
    cells: &mut [&str; 4],
) -> &'static str {
    let abort = || cancel.load(Ordering::Acquire).then_some("cancelled");
    for (index, cell) in cells.iter_mut().enumerate() {
        if abort().is_some() {
            return "CANCELLED";
        }
        let now = Instant::now();
        let limit = now + Duration::from_secs(5);
        let scan_end = active_scan_io_deadline().filter(|end| *end <= limit);
        let deadline = scan_end.unwrap_or(limit);
        if now >= deadline {
            return "INCONCLUSIVE";
        }
        let observed = with_scan_io_deadline(Some(deadline), || {
            handshake(addresses[index / 2], port, names[index % 2], scan_end.is_some(), &abort)
        });
        match observed {
            Ok(result) => *cell = result,
            Err(status) => return status,
        }
        if abort().is_some() {
            return "CANCELLED";
        }
    }
    classify(cells)
}

fn handshake(
    ip: IpAddr,
    port: u16,
    sni: &str,
    scan_limited: bool,
    abort: &dyn Fn() -> Option<&'static str>,
) -> Result<&'static str, &'static str> {
    match open_probe_stream_targets_with_options_and_abort(
        &[TargetAddress::Ip(ip)],
        port,
        &direct_transport(),
        Some(sni),
        &ProbeStreamOptions::default(),
        abort,
    ) {
        Ok(_) => Ok("OK"),
        Err(err) if err.message == "probe_aborted:cancelled" => Err("CANCELLED"),
        Err(err) if scan_limited && err.message.contains("scan_deadline_exceeded") => Err("INCONCLUSIVE"),
        Err(err) if err.certificate_exchange_failed() => Ok("CERTIFICATE_ERROR"),
        Err(err) if err.stage == ProbeStreamFailureStage::TcpConnect && !err.message.starts_with("protect_failed:") => {
            Ok("CONNECT_ERROR")
        }
        Err(err) if err.stage == ProbeStreamFailureStage::TlsHandshake && !err.sent_complete_client_hello() => {
            Ok("CONNECT_ERROR")
        }
        Err(err) if err.stage == ProbeStreamFailureStage::TlsHandshake => Ok(
            if err.message == std::io::ErrorKind::TimedOut.to_string() || err.message.contains("scan_deadline_exceeded")
            {
                "TIMEOUT"
            } else {
                "TLS_ERROR"
            },
        ),
        Err(_) => Err("UNSUPPORTED"),
    }
}

fn classify(cells: &[&str; 4]) -> &'static str {
    if cells.contains(&"CERTIFICATE_ERROR") || cells.contains(&"NOT_RUN") || !cells.contains(&"OK") {
        return "INCONCLUSIVE";
    }
    let ok = cells.map(|cell| cell == "OK");
    match ok {
        [true, true, true, true] => "ALL_OK",
        [true, true, false, false] | [false, false, true, true] => "ADDRESS_PATTERN",
        [true, false, true, false] | [false, true, false, true] if !cells.contains(&"CONNECT_ERROR") => "NAME_PATTERN",
        _ => "MIXED",
    }
}

fn outcome(status: &str) -> &'static str {
    match status {
        "ALL_OK" => "tls_matrix_all_ok",
        "ADDRESS_PATTERN" => "tls_matrix_address_pattern",
        "NAME_PATTERN" => "tls_matrix_name_pattern",
        "MIXED" => "tls_matrix_mixed",
        "CANCELLED" => "tls_matrix_cancelled",
        "UNSUPPORTED" => "tls_matrix_unsupported",
        _ => "tls_matrix_inconclusive",
    }
}

#[cfg(test)]
mod tests;
