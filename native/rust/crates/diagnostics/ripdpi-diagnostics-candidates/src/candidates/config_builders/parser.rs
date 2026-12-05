use super::base::strategy_probe_base;
use ripdpi_proxy_config::ProxyUiConfig;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum ParserCandidate {
    Only,
    UnixEol,
    MethodEol,
    MethodSpace,
    HostPad,
    HostExtraSpace,
    HostTab,
}

impl ParserCandidate {
    pub fn config(self, base: &ProxyUiConfig) -> ProxyUiConfig {
        match self {
            Self::Only => build_parser_only_candidate(base),
            Self::UnixEol => build_parser_unixeol_candidate(base),
            Self::MethodEol => build_parser_methodeol_candidate(base),
            Self::MethodSpace => build_parser_methodspace_candidate(base),
            Self::HostPad => build_parser_hostpad_candidate(base),
            Self::HostExtraSpace => build_parser_host_extra_space_candidate(base),
            Self::HostTab => build_parser_host_tab_candidate(base),
        }
    }
}

fn build_parser_only_candidate(base: &ProxyUiConfig) -> ProxyUiConfig {
    let mut config = strategy_probe_base(base);
    config.parser_evasions.host_mixed_case = true;
    config.parser_evasions.domain_mixed_case = true;
    config.parser_evasions.host_remove_spaces = true;
    config
}

fn build_parser_unixeol_candidate(base: &ProxyUiConfig) -> ProxyUiConfig {
    let mut config = build_parser_only_candidate(base);
    config.parser_evasions.http_unix_eol = true;
    config
}

fn build_parser_methodeol_candidate(base: &ProxyUiConfig) -> ProxyUiConfig {
    let mut config = build_parser_only_candidate(base);
    config.parser_evasions.http_method_eol = true;
    config
}

fn build_parser_methodspace_candidate(base: &ProxyUiConfig) -> ProxyUiConfig {
    let mut config = build_parser_only_candidate(base);
    config.parser_evasions.http_method_space = true;
    config
}

fn build_parser_hostpad_candidate(base: &ProxyUiConfig) -> ProxyUiConfig {
    let mut config = build_parser_only_candidate(base);
    config.parser_evasions.http_host_pad = true;
    config
}

fn build_parser_host_extra_space_candidate(base: &ProxyUiConfig) -> ProxyUiConfig {
    let mut config = build_parser_only_candidate(base);
    config.parser_evasions.http_host_extra_space = true;
    config
}

fn build_parser_host_tab_candidate(base: &ProxyUiConfig) -> ProxyUiConfig {
    let mut config = build_parser_only_candidate(base);
    config.parser_evasions.http_host_tab = true;
    config
}
