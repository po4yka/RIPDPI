use crate::{ConfigError, ParseResult};

use super::options::{OptionOutcome, handle_option};
use super::state::CliState;

pub(super) fn parse_options(args: &[String], state: &mut CliState) -> Result<Option<ParseResult>, ConfigError> {
    let mut idx = 0usize;
    while idx < args.len() {
        let arg = &args[idx];
        match handle_option(arg, args, &mut idx, state)? {
            OptionOutcome::Handled => {}
            OptionOutcome::Help => return Ok(Some(ParseResult::Help)),
            OptionOutcome::Version => return Ok(Some(ParseResult::Version)),
            OptionOutcome::Unknown => return Err(ConfigError::invalid(arg, Option::<String>::None)),
        }
        idx += 1;
    }

    Ok(None)
}
