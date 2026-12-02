use crate::{AUTO_SORT, ConfigError, StartupEnv, data_from_str};

use super::helpers::unrestricted;
use super::parser::parse_options;
use super::state::CliState;

pub fn shadowed_cli_groups(args: &[String]) -> Vec<usize> {
    let mut state = CliState::new(&StartupEnv::default());
    state.read_bytes =
        |spec| data_from_str(spec.strip_prefix(':').ok_or_else(|| ConfigError::invalid("file", None::<String>))?);
    if !matches!(parse_options(args, &mut state), Ok(None)) || state.config.adaptive.auto_level & AUTO_SORT != 0 {
        return Vec::new();
    }
    let authored = state.config.groups.len();
    let Ok(config) = state.finish() else { return Vec::new() };
    let groups = &config.groups[..authored];
    let Some(blocker) = groups.iter().position(unrestricted) else { return Vec::new() };
    let mut affected: Vec<usize> = groups
        .iter()
        .enumerate()
        .skip(blocker + 1)
        .filter(|(_, group)| group.matches.detect == 0)
        .map(|(index, _)| index + 1)
        .collect();
    if !affected.is_empty() {
        affected.insert(0, blocker + 1);
    }
    affected
}
