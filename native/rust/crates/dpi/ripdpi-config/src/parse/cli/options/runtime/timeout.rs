use crate::{ConfigError, RuntimeConfig};

pub(super) fn parse_timeout(spec: &str, config: &mut RuntimeConfig) -> Result<(), ConfigError> {
    let mut parts = spec.split(':');
    config.timeouts.timeout_ms =
        seconds_to_millis(parts.next().ok_or_else(|| ConfigError::invalid("--timeout", Some(spec)))?)?;
    if let Some(value) = parts.next() {
        config.timeouts.partial_timeout_ms = seconds_to_millis(value)?;
    }
    if let Some(value) = parts.next() {
        config.timeouts.timeout_count_limit =
            value.parse::<i32>().map_err(|_| ConfigError::invalid("--timeout", Some(spec)))?;
    }
    if let Some(value) = parts.next() {
        config.timeouts.timeout_bytes_limit =
            value.parse::<i32>().map_err(|_| ConfigError::invalid("--timeout", Some(spec)))?;
    }
    if parts.next().is_some() {
        return Err(ConfigError::invalid("--timeout", Some(spec)));
    }
    Ok(())
}

pub(super) fn seconds_to_millis(spec: &str) -> Result<u32, ConfigError> {
    let seconds = spec.parse::<f64>().map_err(|_| ConfigError::invalid("--timeout", Some(spec)))?;
    let millis = seconds * 1000.0;
    if !millis.is_finite() || millis < 0.0 || millis > f64::from(u32::MAX) {
        return Err(ConfigError::invalid("--timeout", Some(spec)));
    }
    Ok(millis as u32)
}
