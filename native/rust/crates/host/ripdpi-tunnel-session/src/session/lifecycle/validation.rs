use crate::config::{TunnelLogContext, config_from_payload, parse_tunnel_config_json, sanitize_log_context};

pub(crate) struct ParsedSessionConfig {
    pub(crate) config: ripdpi_tunnel_config::Config,
    pub(crate) log_context: Option<TunnelLogContext>,
}

pub(crate) fn parse_session_config(json: &str) -> Result<ParsedSessionConfig, String> {
    let payload = parse_tunnel_config_json(json)?;
    let log_context = sanitize_log_context(payload.log_context.clone());
    let config = config_from_payload(payload)?;

    Ok(ParsedSessionConfig { config, log_context })
}

pub(crate) fn validate_tun_fd(tun_fd: i32) -> Result<(), &'static str> {
    if tun_fd < 0 { Err("Invalid TUN file descriptor") } else { Ok(()) }
}
