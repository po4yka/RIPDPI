mod adaptive_runtime_context;
mod chain;
mod destination_routing;
mod fake_packet;
mod legacy_payload_adapter;
mod listen;
mod protocol;
mod relay;
mod shared;
mod warp;

#[cfg(test)]
pub(crate) use destination_routing::compute_canonical_digest;

use ripdpi_config::{RuntimeConfig, StartupEnv};

use crate::presets;
use crate::types::{
    ProxyConfigError, ProxyConfigPayload, ProxyUiConfig, RuntimeConfigEnvelope, validate_schema_version,
};

pub use chain::{parse_tcp_chain_step_kind, parse_udp_chain_step_kind};
pub use fake_packet::{
    normalize_fake_tls_sni_mode, parse_http_fake_profile, parse_tls_fake_profile, parse_udp_fake_profile,
};
pub use legacy_payload_adapter::{parse_desync_mode, parse_proxy_config_json};
pub use protocol::{parse_quic_fake_profile, parse_quic_initial_mode};

pub fn runtime_config_from_payload(payload: ProxyConfigPayload) -> Result<RuntimeConfig, ProxyConfigError> {
    runtime_config_envelope_from_payload(payload).map(|envelope| envelope.config)
}

pub fn runtime_config_envelope_from_payload(
    payload: ProxyConfigPayload,
) -> Result<RuntimeConfigEnvelope, ProxyConfigError> {
    // Reject any payload carrying an unsupported `schemaVersion` envelope value.
    // Covers payloads built outside `parse_proxy_config_json` (e.g. constructed
    // directly or via `serde_json::from_value`).
    validate_schema_version(&payload)?;
    let mut envelope = match payload {
        ProxyConfigPayload::CommandLine {
            args,
            host_autolearn_store_path,
            destination_routing,
            geoip_db_path,
            geosite_db_path,
            runtime_context,
            log_context,
            session_overrides,
            schema_version: _,
        } => {
            let mut config = runtime_config_from_command_line(args)?;
            config.destination_routing = destination_routing::convert(destination_routing)?;
            config.process.geoip_db_path = normalized_optional_path(geoip_db_path);
            config.process.geosite_db_path = normalized_optional_path(geosite_db_path);
            config.host_autolearn.store_path = host_autolearn_store_path
                .as_deref()
                .map(str::trim)
                .filter(|value| !value.is_empty())
                .map(ToOwned::to_owned);
            adaptive_runtime_context::apply_session_overrides(&mut config, session_overrides)?;
            if !config.network.listen.listen_ip.is_loopback()
                && config.network.listen.auth_token.as_deref().is_none_or(str::is_empty)
            {
                return Err(ProxyConfigError::InvalidConfig(
                    "Non-loopback proxy listeners require listen.authToken".to_string(),
                ));
            }
            RuntimeConfigEnvelope {
                config,
                runtime_context: adaptive_runtime_context::sanitize_runtime_context(runtime_context),
                log_context: adaptive_runtime_context::sanitize_log_context(log_context),
                native_log_level: None,
            }
        }
        ProxyConfigPayload::Ui {
            strategy_preset,
            mut config,
            runtime_context,
            log_context,
            session_overrides,
            schema_version: _,
        } => {
            let preset_id_opt = strategy_preset.as_deref().map(str::to_owned);
            if let Some(ref preset_id) = preset_id_opt {
                presets::apply_preset(preset_id, &mut config)?;
            }

            let native_log_level = config.native_log_level.clone();
            let mut runtime_config = runtime_config_from_ui(config)?;
            let runtime_preset_id = preset_id_opt.as_deref().unwrap_or("ripdpi_default");
            presets::apply_runtime_preset(runtime_preset_id, &mut runtime_config)?;
            adaptive_runtime_context::apply_session_overrides(&mut runtime_config, session_overrides)?;

            RuntimeConfigEnvelope {
                config: runtime_config,
                runtime_context: adaptive_runtime_context::sanitize_runtime_context(runtime_context),
                log_context: adaptive_runtime_context::sanitize_log_context(log_context),
                native_log_level,
            }
        }
    };
    if envelope.config.process.protect_path.is_none() {
        envelope.config.process.protect_path =
            envelope.runtime_context.as_ref().and_then(|context| context.protect_path.clone());
    }
    Ok(envelope)
}

pub fn runtime_config_from_command_line(mut args: Vec<String>) -> Result<RuntimeConfig, ProxyConfigError> {
    if args.first().is_some_and(|value| !value.starts_with('-')) {
        args.remove(0);
    }

    let parsed = ripdpi_config::parse_cli(&args, &StartupEnv::default())
        .map_err(|err| ProxyConfigError::InvalidConfig(format!("Invalid command-line proxy config: {}", err.option)))?;

    match parsed {
        ripdpi_config::ParseResult::Run(config) => {
            #[cfg(not(feature = "privileged-packets"))]
            let config = {
                let mut config = config;
                for group in &mut config.groups {
                    chain::normalize_command_line_group(group);
                }
                config
            };
            Ok(*config)
        }
        _ => Err(ProxyConfigError::InvalidConfig(
            "Command-line proxy config must resolve to a runnable config".to_string(),
        )),
    }
}

pub fn runtime_config_from_ui(payload: ProxyUiConfig) -> Result<RuntimeConfig, ProxyConfigError> {
    let ProxyUiConfig {
        listen,
        protocols,
        chains,
        fake_packets,
        parser_evasions,
        adaptive_fallback,
        quic,
        hosts,
        upstream_relay,
        warp,
        host_autolearn,
        ws_tunnel,
        destination_routing,
        native_log_level: _,
        #[cfg(feature = "privileged-packets")]
        root_mode,
        #[cfg(feature = "privileged-packets")]
        root_helper_socket_path,
        geoip_db_path,
        geosite_db_path,
        environment_kind,
    } = payload;
    #[cfg(not(feature = "privileged-packets"))]
    let root_mode = false;

    let mut config = RuntimeConfig {
        destination_routing: destination_routing::convert(destination_routing)?,
        awg_dns_servers: warp::resolver_authority(&warp)?,
        ..RuntimeConfig::default()
    };
    config.process.geoip_db_path = normalized_optional_path(geoip_db_path);
    config.process.geosite_db_path = normalized_optional_path(geosite_db_path);
    listen::apply_listen_section(&mut config, &listen)?;
    protocol::apply_protocol_section(&mut config, &protocols, &quic)?;
    relay::validate_egress_requirements(&upstream_relay, config.network.udp)?;
    adaptive_runtime_context::apply_runtime_section(&mut config, &adaptive_fallback, &host_autolearn, &ws_tunnel)?;

    let mut groups = Vec::new();
    warp::append_control_plane_group(&mut groups, &warp)?;
    protocol::append_whitelist_group(&mut groups, &hosts)?;
    warp::append_routed_group(&mut groups, &warp)?;

    let relay_upstream = relay::build_upstream(&upstream_relay)?;
    relay::attach_upstream_to_existing_groups(&mut groups, relay_upstream.as_ref());

    let (mut primary_group, group_protocol_state) =
        protocol::build_primary_group(groups.len(), &hosts, &protocols, &quic, &parser_evasions)?;
    chain::apply_chain_section(
        &mut primary_group,
        &chains,
        #[cfg(feature = "privileged-packets")]
        root_mode,
    )?;
    fake_packet::apply_fake_packet_section(&mut primary_group, &fake_packets, root_mode)?;
    #[cfg(not(feature = "privileged-packets"))]
    chain::normalize_packet_options(&mut primary_group.actions);
    relay::attach_upstream_to_group(&mut primary_group, relay_upstream.as_ref());

    let primary_group_snapshot = primary_group.clone();
    groups.push(primary_group);
    protocol::append_udp_group(
        &mut groups,
        &primary_group_snapshot,
        fake_packets.fake_ttl,
        group_protocol_state.udp_enabled,
    )?;
    adaptive_runtime_context::append_fallback_groups(
        &mut groups,
        &config,
        group_protocol_state.tcp_proto,
        group_protocol_state.udp_enabled,
        &adaptive_fallback,
    );
    // UDP and adaptive fallback groups are synthesized after the initial
    // relay pass. Fill only missing upstreams so WARP/AWG routing keeps its
    // explicitly configured SOCKS endpoint.
    relay::attach_upstream_to_existing_groups(&mut groups, relay_upstream.as_ref());
    // The internal AmneziaWG marker means every route must use the AWG
    // loopback egress. Apply it after all synthesized groups so no earlier
    // TCP/UDP/adaptive match can fall through to a direct socket.
    warp::attach_all_traffic_upstream(&mut groups, &warp)?;

    if upstream_relay.enabled && upstream_relay.kind == "tor" {
        config.network.remote_dns_upstream = relay_upstream.as_ref().map(|upstream| upstream.addr);
    }
    adaptive_runtime_context::finalize_ui_config(
        config,
        groups,
        &host_autolearn,
        #[cfg(feature = "privileged-packets")]
        root_mode,
        #[cfg(feature = "privileged-packets")]
        root_helper_socket_path,
        environment_kind.as_deref(),
    )
}

fn normalized_optional_path(path: Option<String>) -> Option<String> {
    path.as_deref().map(str::trim).filter(|value| !value.is_empty()).map(ToOwned::to_owned)
}
