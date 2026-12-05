use crate::{ConfigError, OffsetExpr};

pub(super) fn next_value<'a>(args: &'a [String], idx: &mut usize, option: &str) -> Result<&'a str, ConfigError> {
    *idx += 1;
    args.get(*idx).map(String::as_str).ok_or_else(|| ConfigError::invalid(option, Option::<String>::None))
}

pub(super) fn parse_ttl_byte(arg: &str, value: &str) -> Result<u8, ConfigError> {
    let ttl = value.parse::<u16>().map_err(|_| ConfigError::invalid(arg, Some(value)))?;
    if ttl == 0 || ttl > 255 {
        return Err(ConfigError::invalid(arg, Some(value)));
    }
    Ok(ttl as u8)
}

pub(super) fn repeats_or_skips(offset: OffsetExpr) -> bool {
    offset.repeats > 1 || offset.skip != 0
}
