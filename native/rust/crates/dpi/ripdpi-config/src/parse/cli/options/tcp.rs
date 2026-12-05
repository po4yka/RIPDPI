use ripdpi_packets::{MH_DMIX, MH_HMIX, MH_METHODEOL, MH_SPACE, MH_UNIXEOL};

use crate::{
    ConfigError, DesyncGroup, EntropyMode, FM_DUPSID, FM_ORIG, FM_PADENCAP, FM_RAND, FM_RNDSNI, SeqOverlapFakeMode,
    TcpChainStep, TcpChainStepKind, TcpFlagOverrides, TcpSeqOverlapPayload, WsizeConfig,
};

use super::super::state::CliState;
use super::{next_value, parse_ttl_byte};
use crate::parse::fake_profiles::{
    data_from_str, parse_http_fake_profile, parse_tls_fake_profile, parse_udp_fake_profile,
};
use crate::parse::offsets::{parse_auto_ttl_spec, parse_offset_expr};

#[cfg(test)]
mod tests;

pub(super) fn handle(arg: &str, args: &[String], idx: &mut usize, state: &mut CliState) -> Result<bool, ConfigError> {
    match arg {
        "-S" | "--md5sig" => state.group().actions.md5sig = true,
        "-Y" | "--drop-sack" => state.group().actions.drop_sack = true,
        "--window-clamp" => {
            let value = next_value(args, idx, arg)?;
            state.group().actions.window_clamp = Some(parse_window_clamp(arg, value)?);
        }
        "--wsize" => {
            let value = next_value(args, idx, arg)?;
            state.group().actions.wsize = Some(parse_wsize(arg, value)?);
        }
        "--strip-timestamps" => state.group().actions.strip_timestamps = true,
        "--entropy-target" => {
            let value = next_value(args, idx, arg)?;
            let f = value.parse::<f32>().map_err(|_| ConfigError::invalid(arg, Some(value)))?;
            state.group().actions.entropy_padding_target_permil = Some((f * 1000.0) as u32);
        }
        "--entropy-max-pad" => {
            let value = next_value(args, idx, arg)?;
            state.group().actions.entropy_padding_max =
                value.parse::<u32>().map_err(|_| ConfigError::invalid(arg, Some(value)))?;
        }
        "--entropy-mode" => {
            let value = next_value(args, idx, arg)?;
            state.group().actions.entropy_mode = match value {
                "popcount" => EntropyMode::Popcount,
                "shannon" => EntropyMode::Shannon,
                "combined" | "auto" => EntropyMode::Combined,
                _ => return Err(ConfigError::invalid(arg, Some(value))),
            };
        }
        "--shannon-target" => {
            let value = next_value(args, idx, arg)?;
            let f = value.parse::<f32>().map_err(|_| ConfigError::invalid(arg, Some(value)))?;
            if !(0.0..=8.0).contains(&f) {
                return Err(ConfigError::invalid(arg, Some(value)));
            }
            state.group().actions.shannon_entropy_target_permil = Some((f * 1000.0) as u32);
        }
        "-s" | "--split" | "--seqovl" | "-d" | "--disorder" | "-o" | "--oob" | "-q" | "--disoob" | "-f" | "--fake" => {
            let offset = parse_offset_expr(next_value(args, idx, arg)?)?;
            if matches!(arg, "-s" | "--split" | "-o" | "--oob" | "-q" | "--disoob") && repeats_or_skips(offset) {
                return Err(ConfigError::invalid(arg, Some("offset cannot repeat or skip")));
            }
            if arg == "--seqovl" {
                if state.group().actions.tcp_chain.iter().any(|step| step.kind() == TcpChainStepKind::SeqOverlap) {
                    return Err(ConfigError::invalid(arg, Some("seqovl already declared for this group")));
                }
                if state.group().actions.tcp_chain.iter().any(|step| !step.kind().is_tls_prelude()) {
                    return Err(ConfigError::invalid(arg, Some("seqovl must be the first tcp send step")));
                }
                let step = TcpChainStep::new(TcpChainStepKind::SeqOverlap, offset)
                    .with_seq_overlap_payload(TcpSeqOverlapPayload::profile(12));
                state.group().actions.tcp_chain.push(step);
            } else {
                let kind = match arg {
                    "-s" | "--split" => TcpChainStepKind::Split,
                    "-d" | "--disorder" => TcpChainStepKind::Disorder,
                    "-o" | "--oob" => TcpChainStepKind::Oob,
                    "-q" | "--disoob" => TcpChainStepKind::Disoob,
                    _ => TcpChainStepKind::Fake,
                };
                state.group().actions.tcp_chain.push(TcpChainStep::new(kind, offset));
            }
        }
        "--seqovl-overlap" => {
            let value = next_value(args, idx, arg)?;
            let overlap = value.parse::<i32>().map_err(|_| ConfigError::invalid(arg, Some(value)))?;
            if !(1..=32).contains(&overlap) {
                return Err(ConfigError::invalid(arg, Some(value)));
            }
            let step =
                seqovl_step_mut(state.group()).ok_or_else(|| ConfigError::invalid(arg, Some("missing --seqovl")))?;
            let fake_mode = step.seq_overlap_payload().map_or(SeqOverlapFakeMode::Profile, |payload| payload.fake_mode);
            step.apply_seq_overlap_payload(TcpSeqOverlapPayload {
                overlap_size: overlap,
                fake_mode,
                fake_flags: TcpFlagOverrides::disabled(),
            });
        }
        "--seqovl-fake-mode" => {
            let value = next_value(args, idx, arg)?;
            let fake_mode = match value.trim().to_ascii_lowercase().as_str() {
                "profile" => SeqOverlapFakeMode::Profile,
                "rand" => SeqOverlapFakeMode::Rand,
                _ => return Err(ConfigError::invalid(arg, Some(value))),
            };
            let step =
                seqovl_step_mut(state.group()).ok_or_else(|| ConfigError::invalid(arg, Some("missing --seqovl")))?;
            let overlap_size = step.seq_overlap_payload().map_or(12, |payload| payload.overlap_size);
            step.apply_seq_overlap_payload(TcpSeqOverlapPayload {
                overlap_size,
                fake_mode,
                fake_flags: TcpFlagOverrides::disabled(),
            });
        }
        "-t" | "--ttl" => {
            state.group().actions.ttl = Some(parse_ttl_byte(arg, next_value(args, idx, arg)?)?);
        }
        "--auto-ttl" => {
            state.group().actions.auto_ttl = Some(parse_auto_ttl_spec(next_value(args, idx, arg)?)?);
        }
        "-O" | "--fake-offset" => {
            let value = next_value(args, idx, arg)?;
            let expr = parse_offset_expr(value)?;
            if !expr.supports_fake_offset() {
                return Err(ConfigError::invalid(arg, Some(value)));
            }
            state.group().actions.fake_offset = Some(expr);
        }
        "-Q" | "--fake-tls-mod" => {
            let value = next_value(args, idx, arg)?;
            for token in value.split(',') {
                apply_fake_tls_mod_token(state.group(), token, arg, value)?;
            }
        }
        "-n" | "--fake-sni" => {
            state.group().actions.fake_sni_list.push(next_value(args, idx, arg)?.to_owned());
        }
        "-l" | "--fake-data" => {
            let value = next_value(args, idx, arg)?;
            if state.group().actions.fake_data.is_none() {
                state.group().actions.fake_data = Some((state.read_bytes)(value)?);
            }
        }
        "--fake-http-profile" => {
            state.group().actions.http_fake_profile = parse_http_fake_profile(next_value(args, idx, arg)?)?;
        }
        "--fake-tls-profile" => {
            state.group().actions.tls_fake_profile = parse_tls_fake_profile(next_value(args, idx, arg)?)?;
        }
        "--fake-udp-profile" => {
            state.group().actions.udp_fake_profile = parse_udp_fake_profile(next_value(args, idx, arg)?)?;
        }
        "-e" | "--oob-data" => {
            let value = next_value(args, idx, arg)?;
            let bytes = data_from_str(value)?;
            state.group().actions.oob_data = bytes.first().copied();
        }
        "-M" | "--mod-http" => {
            let value = next_value(args, idx, arg)?;
            for token in value.split(',') {
                match token.chars().next() {
                    Some('r') => state.group().actions.mod_http |= MH_SPACE,
                    Some('h') => state.group().actions.mod_http |= MH_HMIX,
                    Some('d') => state.group().actions.mod_http |= MH_DMIX,
                    Some('m') => state.group().actions.mod_http |= MH_METHODEOL,
                    Some('u') => state.group().actions.mod_http |= MH_UNIXEOL,
                    _ => return Err(ConfigError::invalid(arg, Some(value))),
                }
            }
        }
        "-r" | "--tlsrec" => {
            let value = next_value(args, idx, arg)?;
            let expr = parse_offset_expr(value)?;
            if expr.absolute_positive().is_some_and(|pos| pos > u16::MAX as i64) {
                return Err(ConfigError::invalid(arg, Some(value)));
            }
            state.group().actions.tcp_chain.push(TcpChainStep::new(TcpChainStepKind::TlsRec, expr));
        }
        "-m" | "--tlsminor" => {
            let value = next_value(args, idx, arg)?;
            state.group().actions.tlsminor = Some(parse_ttl_byte(arg, value)?);
        }
        _ => return Ok(false),
    }

    Ok(true)
}

/// Returns whether `offset` asks for more than one split point: a repeat count above 1 or a skip.
fn repeats_or_skips(offset: crate::OffsetExpr) -> bool {
    offset.repeats > 1 || offset.skip != 0
}

fn seqovl_step_mut(group: &mut DesyncGroup) -> Option<&mut TcpChainStep> {
    group.actions.tcp_chain.iter_mut().rev().find(|step| step.kind() == TcpChainStepKind::SeqOverlap)
}

fn parse_wsize(arg: &str, value: &str) -> Result<WsizeConfig, ConfigError> {
    let invalid = || ConfigError::invalid(arg, Some(value.to_string()));
    let (win_str, scale_str) = value.split_once(':').map_or((value, None), |(w, s)| (w, Some(s)));
    let window = win_str.parse::<u32>().map_err(|_| invalid())?;
    let scale = scale_str.map(|s| s.parse::<u8>().map_err(|_| invalid())).transpose()?;
    let config = WsizeConfig { window, scale };
    config.receive_buffer_size().ok_or_else(invalid)?;
    Ok(config)
}

pub(crate) fn parse_window_clamp(arg: &str, value: &str) -> Result<u32, ConfigError> {
    let clamp = value.parse::<u32>().map_err(|_| ConfigError::invalid(arg, Some(value)))?;
    if !(1..=i32::MAX as u32).contains(&clamp) {
        return Err(ConfigError::invalid(arg, Some(value)));
    }
    Ok(clamp)
}

fn apply_fake_tls_mod_token(
    group: &mut DesyncGroup,
    token: &str,
    arg: &str,
    raw_value: &str,
) -> Result<(), ConfigError> {
    let token = token.trim();
    if token.is_empty() {
        return Err(ConfigError::invalid(arg, Some(raw_value)));
    }
    match token {
        "rand" => group.actions.fake_mod |= FM_RAND,
        "orig" => group.actions.fake_mod |= FM_ORIG,
        "rndsni" => group.actions.fake_mod |= FM_RNDSNI,
        "dupsid" => group.actions.fake_mod |= FM_DUPSID,
        "padencap" => group.actions.fake_mod |= FM_PADENCAP,
        _ => {
            let Some((name, value)) = token.split_once('=') else {
                return Err(ConfigError::invalid(arg, Some(raw_value)));
            };
            match name {
                "m" | "msize" => {
                    group.actions.fake_tls_size =
                        value.parse::<i32>().map_err(|_| ConfigError::invalid(arg, Some(raw_value)))?;
                }
                _ => return Err(ConfigError::invalid(arg, Some(raw_value))),
            }
        }
    }
    Ok(())
}
