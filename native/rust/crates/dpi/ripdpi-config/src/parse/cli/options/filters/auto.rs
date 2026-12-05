use crate::{
    AUTO_NOPOST, AUTO_RECONN, AUTO_SORT, ConfigError, DETECT_CONNECT, DETECT_DNS_TAMPER, DETECT_HTTP_BLOCKPAGE,
    DETECT_HTTP_LOCAT, DETECT_QUIC_BREAKAGE, DETECT_RECONN, DETECT_SILENT_DROP, DETECT_TCP_RESET, DETECT_TLS_ALERT,
    DETECT_TLS_ERR, DETECT_TLS_HANDSHAKE_FAILURE, DETECT_TORST,
};

use super::super::super::args::next_value;
use super::super::super::state::CliState;

pub(super) fn handle_auto_mode(
    arg: &str,
    args: &[String],
    idx: &mut usize,
    state: &mut CliState,
) -> Result<(), ConfigError> {
    let value = next_value(args, idx, arg)?;
    for token in value.split(',') {
        match token.chars().next() {
            Some('0' | '2') => {
                state.config.adaptive.auto_level |= AUTO_NOPOST;
                if token.starts_with('2') {
                    state.config.adaptive.auto_level |= AUTO_SORT;
                }
            }
            Some('1') => {}
            Some('3' | 's') => state.config.adaptive.auto_level |= AUTO_SORT,
            Some('r') => state.config.adaptive.auto_level = 0,
            _ => return Err(ConfigError::invalid(arg, Some(value))),
        }
    }
    Ok(())
}

pub(super) fn handle_auto(
    arg: &str,
    args: &[String],
    idx: &mut usize,
    state: &mut CliState,
) -> Result<(), ConfigError> {
    let value = next_value(args, idx, arg)?;
    if state.config.groups.get(state.current_group_index).is_some_and(super::super::super::groups::unrestricted) {
        state.all_limited = false;
    }
    state.add_current_group()?;
    for token in value.split(',') {
        if token.starts_with("p=") {
            set_previous_priority(state, token)?;
            continue;
        }
        match parse_auto_detect_token(token) {
            Some(bits) => state.group().matches.detect |= bits,
            None => return Err(ConfigError::invalid("--auto", Some(token))),
        }
    }
    if state.group().matches.detect != 0 {
        state.config.adaptive.auto_level |= AUTO_RECONN;
    }
    Ok(())
}

fn set_previous_priority(state: &mut CliState, token: &str) -> Result<(), ConfigError> {
    let (_, pri) = token.split_once('=').ok_or_else(|| ConfigError::invalid("--auto", Some(token)))?;
    let pri = pri.parse::<f32>().map_err(|_| ConfigError::invalid("--auto", Some(token)))?;
    if let Some(prev) = state.config.groups.get_mut(state.current_group_index - 1) {
        prev.policy.pri = pri as i32;
    }
    Ok(())
}

fn parse_auto_detect_token(token: &str) -> Option<u32> {
    match token.trim().to_ascii_lowercase().as_str() {
        "t" | "torst" => Some(DETECT_TORST),
        "tcp_reset" => Some(DETECT_TCP_RESET),
        "silent_drop" => Some(DETECT_SILENT_DROP),
        "r" | "redirect" => Some(DETECT_HTTP_LOCAT),
        "http_blockpage" => Some(DETECT_HTTP_BLOCKPAGE),
        "a" | "s" | "ssl_err" => Some(DETECT_TLS_ERR),
        "tls_handshake_failure" => Some(DETECT_TLS_HANDSHAKE_FAILURE),
        "tls_alert" => Some(DETECT_TLS_ALERT),
        "k" | "reconn" => Some(DETECT_RECONN),
        "c" | "connect" => Some(DETECT_CONNECT),
        "dns_tamper" => Some(DETECT_DNS_TAMPER),
        "quic_breakage" => Some(DETECT_QUIC_BREAKAGE),
        "n" | "none" => Some(0),
        _ => None,
    }
}
