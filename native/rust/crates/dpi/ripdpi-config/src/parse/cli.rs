use crate::{ConfigError, ParseResult, StartupEnv};

mod helpers;
mod options;
mod parser;
mod shadow;
mod state;
#[cfg(test)]
mod tests;

pub use helpers::{parse_hosts_spec, parse_ipset_spec};

use helpers::split_plugin_options;
use parser::parse_options;
pub use shadow::shadowed_cli_groups;
use state::CliState;

pub fn parse_cli(args: &[String], startup: &StartupEnv) -> Result<ParseResult, ConfigError> {
    let mut state = CliState::new(startup);
    let effective_args =
        if let Some(options) = &startup.ss_plugin_options { split_plugin_options(options) } else { args.to_vec() };

    if let Some(early) = parse_options(&effective_args, &mut state)? {
        return Ok(early);
    }
    Ok(ParseResult::Run(Box::new(state.finish()?)))
}
