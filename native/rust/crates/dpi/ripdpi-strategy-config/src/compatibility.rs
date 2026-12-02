use std::path::{Component, Path};

use serde::Serialize;

use super::{HostSpec, LoadedStrategyConfig, RawConfig, StepType, StrategyStep, load_raw};

include!(concat!(env!("OUT_DIR"), "/stock_functions.rs"));

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
pub struct CompatibilityReport {
    external_hosts: bool,
    rows: Vec<Row>,
}

#[derive(Serialize)]
struct Row {
    strategy: String,
    step: usize,
    name: String,
    reason: &'static str,
}

#[derive(Clone, Copy, PartialEq)]
enum Mode {
    Socket,
    HelperProxy,
    PacketVpn,
}

#[derive(Clone, Copy)]
struct Edition {
    extended: bool,
    library: &'static [&'static str],
    antidpi: &'static [&'static str],
}

#[cfg(any(test, not(feature = "privileged-packets")))]
const STANDARD: Edition = Edition { extended: false, library: STANDARD_LIB, antidpi: STANDARD_ANTIDPI };

#[cfg(any(test, feature = "privileged-packets"))]
const EXTENDED: Edition = Edition { extended: true, library: EXTENDED_LIB, antidpi: EXTENDED_ANTIDPI };

/// Describes each imported step for the selected path in this build. Inspection
/// does not open referenced files or load Lua.
pub fn inspect_compatibility(text: &str, mode: &str) -> Option<CompatibilityReport> {
    #[cfg(feature = "privileged-packets")]
    let edition = EXTENDED;
    #[cfg(not(feature = "privileged-packets"))]
    let edition = STANDARD;
    inspect(text, mode, edition)
}

fn inspect(text: &str, mode: &str, edition: Edition) -> Option<CompatibilityReport> {
    if text.len() > 64 * 1024 {
        return None;
    }
    let mode = match mode {
        "proxy" | "vpn" => Mode::Socket,
        "proxyRoot" if edition.extended => Mode::HelperProxy,
        "vpnRoot" if edition.extended => Mode::PacketVpn,
        _ => return None,
    };
    let (mut raw, yaml): (RawConfig, bool) = match yaml_serde::from_str(text) {
        Ok(raw) => (raw, true),
        Err(_) => (toml::from_str(text).ok()?, false),
    };
    let mut external_hosts = false;
    for strategy in &mut raw.strategies {
        if let HostSpec::Reference(reference) = &strategy.matcher.hosts
            && let Some(path) = reference.strip_prefix('@')
        {
            if !relative_path(path) {
                return None;
            }
            external_hosts = true;
            strategy.matcher.hosts = HostSpec::Empty;
        }
    }
    let config = load_raw(raw, Path::new(".")).ok()?;
    let global = if !yaml {
        Some("yamlRequired")
    } else if mode == Mode::HelperProxy || cannot_activate(&config, edition) {
        Some("profileUnavailable")
    } else {
        None
    };
    let mut rows = Vec::new();
    let mut ingress_seen = false;
    for strategy in &config.strategies {
        let unavailable = !edition.extended
            && (strategy.requires_external_packet_backend()
                || strategy.steps.iter().any(|step| missing_stock_function(step, edition)));
        for (index, step) in strategy.steps.iter().enumerate() {
            let name = if step.kind == StepType::Lua {
                step.function.as_deref().map_or("lua", str::trim)
            } else {
                step.kind.registry_id()
            };
            let is_ingress = matches!(step.kind, StepType::SynAck | StepType::SynAckSplit);
            let reason = global.unwrap_or_else(|| {
                if unavailable {
                    "ruleUnavailable"
                } else if is_ingress && ingress_seen && mode == Mode::PacketVpn {
                    "disabledStep"
                } else {
                    step_reason(step, mode)
                }
            });
            ingress_seen |= is_ingress;
            rows.push(Row { strategy: label(&strategy.id), step: index + 1, name: label(name), reason });
        }
    }
    Some(CompatibilityReport { rows, external_hosts })
}

fn cannot_activate(config: &LoadedStrategyConfig, edition: Edition) -> bool {
    let mut lua = config.strategies.iter().flat_map(|rule| &rule.steps).filter(|step| step.kind == StepType::Lua);
    (edition.extended && config.unsupported_socket_window_step().is_some())
        || lua.any(|step| {
            step.function.as_deref().is_none_or(|name| name.trim().is_empty())
                || step.script_paths.is_empty()
                || step.script_paths.iter().any(|path| {
                    let path = path.trim();
                    !Path::new(path).is_absolute() && !relative_path(path)
                })
                || (edition.extended && missing_stock_function(step, edition))
        })
}

fn label(name: &str) -> String {
    if name.is_empty() || name.contains(['/', '\\']) || name.chars().any(char::is_control) {
        return "…".to_owned();
    }
    name.chars().take(96).collect()
}

fn relative_path(path: &str) -> bool {
    !path.is_empty()
        && Path::new(path).components().all(|item| matches!(item, Component::Normal(_) | Component::CurDir))
}

fn step_reason(step: &StrategyStep, mode: Mode) -> &'static str {
    use StepType as T;
    match &step.kind {
        T::Lua => lua_reason(step, mode),
        T::Udplen if step.delta == Some(0) => "disabledStep",
        T::Fake | T::Udplen | T::Ipv6Ext | T::SynAck | T::SynAckSplit => packet_reason(mode),
        T::Unknown(_) => "unknownStep",
        _ => "noExecutor",
    }
}

fn packet_reason(mode: Mode) -> &'static str {
    if mode == Mode::PacketVpn { "packetConditional" } else { "packetRequired" }
}

// Only these exact path lists get stock-file omission behavior in the socket registry.
fn stock_recipe(step: &StrategyStep) -> Option<bool> {
    let mut paths = step.script_paths.iter().map(String::as_str);
    if paths.next() != Some("zapret-lib.lua") {
        return None;
    }
    match (paths.next(), paths.next()) {
        (None, None) => Some(false),
        (Some("zapret-antidpi.lua"), None) => Some(true),
        _ => None,
    }
}

fn missing_stock_function(step: &StrategyStep, edition: Edition) -> bool {
    if step.kind != StepType::Lua {
        return false;
    }
    let Some(name) = step.function.as_deref().map(str::trim).filter(|name| !name.is_empty()) else { return false };
    let Some(antidpi) = stock_recipe(step) else { return false };
    edition.library.binary_search(&name).is_err() && (!antidpi || edition.antidpi.binary_search(&name).is_err())
}

fn lua_reason(step: &StrategyStep, mode: Mode) -> &'static str {
    let Some(name) = step.function.as_deref().map(str::trim).filter(|name| !name.is_empty()) else {
        return "invalidParameters";
    };
    // Android can rewrite old absolute in-jail paths before activation. The text
    // alone cannot distinguish such a path from an unavailable custom script.
    if step.script_paths.iter().any(|path| Path::new(path.trim()).is_absolute()) {
        return "customLua";
    }
    if step.script_paths.is_empty() || step.script_paths.iter().any(|path| !relative_path(path.trim())) {
        return "invalidParameters";
    }
    let Some(antidpi) = stock_recipe(step) else { return "customLua" };
    if name == "pass" || (name == "drop" && antidpi) {
        return if mode == Mode::PacketVpn { "packetConditional" } else { "socketConditional" };
    }
    if !antidpi {
        return "unknownStep";
    }
    match name {
        "tcpseg" => "invalidParameters",
        "http_domcase" | "http_hostcase" | "http_methodeol" | "http_unixeol" | "udplen" | "dht_dn" => {
            if mode == Mode::PacketVpn { "packetConditional" } else { "payload" }
        }
        "multisplit" => {
            if mode == Mode::PacketVpn {
                "packetConditional"
            } else {
                "orderedBytes"
            }
        }
        "fake"
        | "rst"
        | "synack"
        | "synack_split"
        | "syndata"
        | "wsize"
        | "wssize"
        | "multidisorder"
        | "multidisorder_legacy"
        | "hostfakesplit"
        | "fakedsplit"
        | "fakeddisorder"
        | "oob"
        | "send"
        | "send_timer_delayed"
        | "tls_client_hello_clone"
        | "pktmod" => packet_reason(mode),
        _ => "unknownStep",
    }
}

#[cfg(test)]
mod tests;
