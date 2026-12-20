#![forbid(unsafe_code)]

use std::sync::Arc;

use ripdpi_apps_script_core::{AppsScriptRuntimeConfig, RelayRuntime as AppsScriptRelayRuntime};
use ripdpi_relay_core::{
    ProtectCallback, RelayRuntime as StandardRelayRuntime, ResolvedRelayRuntimeConfig,
    SUPPORTED_NATIVE_CONFIG_SCHEMA_VERSION,
};

#[derive(Clone)]
pub enum SessionRuntime {
    Standard(Arc<StandardRelayRuntime>),
    AppsScript(Arc<AppsScriptRelayRuntime>),
}

impl SessionRuntime {
    /// # Cancel safety:
    /// NOT cancel-safe: use `stop` and await completion so the backend can finish reporting telemetry.
    pub async fn run(&self) -> std::io::Result<()> {
        match self {
            Self::Standard(session) => session.clone().run().await,
            Self::AppsScript(session) => session.clone().run().await,
        }
    }

    pub fn stop(&self) {
        match self {
            Self::Standard(session) => session.stop(),
            Self::AppsScript(session) => session.stop(),
        }
    }

    /// Install a one-shot readiness observer (ADR 0003).
    /// Apps Script returns `false`. Poll its telemetry for readiness.
    pub fn set_readiness_observer(&self, observer: Arc<dyn Fn() + Send + Sync>) -> bool {
        match self {
            Self::Standard(session) => {
                session.set_readiness_observer(observer);
                true
            }
            Self::AppsScript(_) => false,
        }
    }
}

#[derive(serde::Deserialize)]
#[serde(rename_all = "camelCase")]
struct RelayConfigEnvelope {
    schema_version: u32,
    kind: String,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum RelayCreateError {
    InvalidConfiguration,
    UnsupportedSchema,
}

pub fn create_session(
    config_json: &str,
    protector: Option<Arc<dyn ProtectCallback>>,
) -> Result<SessionRuntime, RelayCreateError> {
    let envelope: RelayConfigEnvelope =
        serde_json::from_str(config_json).map_err(|_| RelayCreateError::InvalidConfiguration)?;
    if envelope.schema_version != SUPPORTED_NATIVE_CONFIG_SCHEMA_VERSION {
        return Err(RelayCreateError::UnsupportedSchema);
    }
    if envelope.kind == "google_apps_script" {
        let config =
            AppsScriptRuntimeConfig::from_json(config_json).map_err(|_| RelayCreateError::InvalidConfiguration)?;
        Ok(SessionRuntime::AppsScript(AppsScriptRelayRuntime::new(config)))
    } else {
        let config = serde_json::from_str::<ResolvedRelayRuntimeConfig>(config_json)
            .map_err(|_| RelayCreateError::InvalidConfiguration)?;
        Ok(SessionRuntime::Standard(match protector {
            Some(protector) => StandardRelayRuntime::with_socket_protector(config, protector),
            None => StandardRelayRuntime::new(config),
        }))
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use serde_json::{Value, json};

    fn config(kind: &str) -> Value {
        json!({
            "schemaVersion": 10,
            "enabled": true,
            "kind": kind,
            "profileId": "schema-fixture",
            "server": "127.0.0.1",
            "serverPort": 443,
            "serverName": "localhost",
            "localSocksHost": "127.0.0.1",
            "localSocksPort": 11980,
            "udpEnabled": false,
            "tcpFallbackEnabled": true,
            "tlsFingerprintProfile": "chrome_stable"
        })
    }

    fn apps_script_config() -> Value {
        let mut value = config("google_apps_script");
        value["appsScriptScriptIds"] = json!(["schema-fixture"]);
        value["appsScriptAuthKey"] = json!("schema-fixture-auth");
        value
    }

    #[test]
    fn current_schema_dispatches_standard_and_apps_script_sessions() {
        assert!(matches!(create_session(&config("trojan").to_string(), None), Ok(SessionRuntime::Standard(_))));
        assert!(matches!(create_session(&apps_script_config().to_string(), None), Ok(SessionRuntime::AppsScript(_))));
    }

    #[test]
    fn every_jni_relay_rejects_missing_noncurrent_or_malformed_schema() {
        for payload in [config("trojan"), apps_script_config()] {
            let mut missing = payload.clone();
            missing.as_object_mut().expect("object").remove("schemaVersion");
            assert!(matches!(create_session(&missing.to_string(), None), Err(RelayCreateError::InvalidConfiguration)));
            for schema in [json!(9), json!(11), json!(-1), json!(10.5), json!("10"), Value::Null] {
                let mut invalid = payload.clone();
                invalid["schemaVersion"] = schema.clone();
                let expected = if schema.is_u64() {
                    RelayCreateError::UnsupportedSchema
                } else {
                    RelayCreateError::InvalidConfiguration
                };
                assert_eq!(create_session(&invalid.to_string(), None).err(), Some(expected));
            }
        }
    }

    #[test]
    fn invalid_bodies_do_not_expose_payload_details() {
        for payload in [config("trojan"), apps_script_config()] {
            let mut invalid = payload;
            invalid["serverPort"] = json!("secret");
            invalid["appsScriptScriptIds"] = json!(42);
            assert!(matches!(create_session(&invalid.to_string(), None), Err(RelayCreateError::InvalidConfiguration)));
        }
    }

    #[test]
    fn current_apps_script_schema_keeps_supported_aliases() {
        let payload = json!({"schemaVersion": 10, "kind": "google_apps_script", "script_ids": ["schema-fixture"], "auth_key": "schema-fixture-auth"});
        assert!(matches!(create_session(&payload.to_string(), None), Ok(SessionRuntime::AppsScript(_))));
    }

    #[test]
    fn apps_script_rejects_duplicate_schema_and_kind_fields() {
        for payload in [
            r#"{"schemaVersion":9,"schemaVersion":10,"kind":"google_apps_script","scriptIds":["schema-fixture"],"authKey":"schema-fixture-auth"}"#,
            r#"{"schemaVersion":10,"kind":"trojan","kind":"google_apps_script","scriptIds":["schema-fixture"],"authKey":"schema-fixture-auth"}"#,
        ] {
            assert!(matches!(create_session(payload, None), Err(RelayCreateError::InvalidConfiguration)));
        }
    }
}
