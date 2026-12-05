use crate::{ConfigError, ParseResult, StartupEnv};

mod args;
mod filters;
mod groups;
mod options;
mod parser;
mod shadow;
mod state;
#[cfg(test)]
mod tests;

pub use filters::{parse_hosts_spec, parse_ipset_spec, parse_profile_entries};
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

fn split_plugin_options(spec: &str) -> Vec<String> {
    spec.split(' ').filter(|token| !token.is_empty()).map(ToOwned::to_owned).collect()
}
