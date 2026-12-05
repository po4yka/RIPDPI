mod filters;
mod runtime;
mod tcp;
mod udp;

use crate::{ConfigError, DesyncGroup};

use super::state::CliState;

pub(super) enum OptionOutcome {
    Handled,
    Help,
    Version,
    Unknown,
}

pub(super) fn handle_option(
    arg: &str,
    args: &[String],
    idx: &mut usize,
    state: &mut CliState,
) -> Result<OptionOutcome, ConfigError> {
    match arg {
        "-h" | "--help" => return Ok(OptionOutcome::Help),
        "-v" | "--version" => return Ok(OptionOutcome::Version),
        _ => {}
    }

    if runtime::handle(arg, args, idx, state)? {
        return Ok(OptionOutcome::Handled);
    }
    if filters::handle(arg, args, idx, state)? {
        return Ok(OptionOutcome::Handled);
    }
    if tcp::handle(arg, args, idx, state)? {
        return Ok(OptionOutcome::Handled);
    }
    if udp::handle(arg, args, idx, state)? {
        return Ok(OptionOutcome::Handled);
    }

    Ok(OptionOutcome::Unknown)
}

fn next_value<'a>(args: &'a [String], idx: &mut usize, option: &str) -> Result<&'a str, ConfigError> {
    *idx += 1;
    args.get(*idx).map(String::as_str).ok_or_else(|| ConfigError::invalid(option, Option::<String>::None))
}

fn parse_ttl_byte(arg: &str, value: &str) -> Result<u8, ConfigError> {
    let ttl = value.parse::<u16>().map_err(|_| ConfigError::invalid(arg, Some(value)))?;
    if ttl == 0 || ttl > 255 {
        return Err(ConfigError::invalid(arg, Some(value)));
    }
    Ok(ttl as u8)
}

pub(super) fn unrestricted(group: &DesyncGroup) -> bool {
    group.matches.filters.host_filters_empty()
        && group.matches.proto == 0
        && group.matches.port_filter.is_none()
        && group.matches.detect == 0
        && group.matches.filters.ip_filters_empty()
}
