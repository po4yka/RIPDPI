use jni::EnvUnowned;
use jni::errors::ThrowRuntimeExAndDefault;
use jni::objects::JString;
use jni::sys::jstring;
use ripdpi_runtime_policy::{GeoMatcher, preview_profile};

use ripdpi_proxy_config::{parse_proxy_config_json, runtime_config_envelope_from_payload};

pub fn proxy_profile_address_entry(mut env: EnvUnowned<'_>, config: JString<'_>, target: JString<'_>) -> jstring {
    env.with_env(|env| -> jni::errors::Result<jstring> {
        let target = target.try_to_string(env)?;
        let config = config.try_to_string(env)?;
        let result = evaluate(&config, &target);
        Ok(env.new_string(result)?.into_raw())
    })
    .resolve::<ThrowRuntimeExAndDefault>()
}

pub fn proxy_shadowed_groups_entry(mut env: EnvUnowned<'_>, args: JString<'_>) -> jstring {
    env.with_env(|env| -> jni::errors::Result<jstring> {
        let args = args.try_to_string(env)?;
        let groups =
            serde_json::from_str::<Vec<String>>(&args).map_or_default(|args| ripdpi_config::shadowed_cli_groups(&args));
        Ok(env.new_string(serde_json::json!(groups).to_string())?.into_raw())
    })
    .resolve::<ThrowRuntimeExAndDefault>()
}

fn evaluate(config: &str, target: &str) -> String {
    let Ok(target) = serde_json::from_str(target) else {
        return r#"{"reason":"invalidTarget"}"#.into();
    };
    let Ok(envelope) = parse_proxy_config_json(config).and_then(runtime_config_envelope_from_payload) else {
        return r#"{"reason":"invalidConfig"}"#.into();
    };
    let config = &envelope.config;
    let geo = if config.groups.iter().any(|group| {
        !group.matches.filters.geoip_countries.is_empty() || !group.matches.filters.geosite_categories.is_empty()
    }) {
        ripdpi_proxy_runtime::load_runtime_geo_matcher(config)
    } else {
        None
    };
    match preview_profile(config, &target, geo.as_deref().map(|db| db as &dyn GeoMatcher)) {
        Ok(result) => serde_json::to_string(&result).unwrap_or_else(|_| r#"{"reason":"unavailable"}"#.into()),
        Err(_) => r#"{"reason":"invalidTarget"}"#.into(),
    }
}

#[cfg(test)]
mod tests {
    use super::evaluate;
    use serde_json::Value;

    #[test]
    fn evaluates_the_proxy_configuration_without_starting_a_session() {
        let config = r#"{"kind":"command_line","args":["ripdpi","-H",":^example.test"],"schemaVersion":2}"#;
        let target = r#"{"host":"example.test","ip":"192.0.2.8","port":443,"protocol":"tls"}"#;
        let result: Value = serde_json::from_str(&evaluate(config, target)).unwrap();
        assert_eq!(result["groupIndex"], 0);
        assert_eq!(result["reason"], "exactHost");
        assert_eq!(evaluate("{}", target), r#"{"reason":"invalidConfig"}"#);
        assert_eq!(
            evaluate(config, r#"{"ip":"example.test","port":443,"protocol":"tls"}"#),
            r#"{"reason":"invalidTarget"}"#
        );
    }
}
