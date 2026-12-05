use crate::session_result::{run_session_entry, session_stats_array, session_string, session_value};
use android_support::{sanitize_error_message, throw_illegal_argument_env, throw_runtime_exception};
use jni::objects::JString;
use jni::sys::{jint, jlong, jlongArray, jstring};
use jni::{EnvUnowned, Outcome};
use ripdpi_tunnel_session::{
    TunnelSessionId, create_session, destroy_session, session_forwarding_evidence_json, session_icmp_ingress_packets,
    session_telemetry_json, start_session, stop_session,
};

pub(crate) fn tunnel_create_entry(env: EnvUnowned<'_>, config_json: JString) -> jlong {
    run_session_entry(env, "Tunnel session creation", 0, move |env| {
        let Ok(json) = config_json.try_to_string(env) else {
            throw_illegal_argument_env(env, "Invalid tunnel config payload");
            return 0;
        };
        session_value(env, create_session(&json).map(TunnelSessionId::as_i64), 0)
    })
}

pub(crate) fn tunnel_start_entry(env: EnvUnowned<'_>, handle: jlong, tun_fd: jint) {
    run_session_entry(env, "Tunnel session start", (), move |env| {
        session_value(env, start_session(TunnelSessionId::from_i64(handle), tun_fd), ());
    });
}

pub(crate) fn tunnel_stop_entry(env: EnvUnowned<'_>, handle: jlong) {
    run_session_entry(env, "Tunnel session stop", (), move |env| {
        session_value(env, stop_session(TunnelSessionId::from_i64(handle)), ());
    });
}

pub(crate) fn tunnel_stats_entry(env: EnvUnowned<'_>, handle: jlong) -> jlongArray {
    run_session_entry(env, "Tunnel stats retrieval", std::ptr::null_mut(), move |env| session_stats_array(env, handle))
}

pub(crate) fn tunnel_forwarding_evidence_entry(mut env: EnvUnowned<'_>, handle: jlong) -> jstring {
    android_support::init_android_logging("ripdpi-tunnel-native");
    match env
        .with_env(move |env| -> jni::errors::Result<jstring> {
            Ok(session_string(env, session_forwarding_evidence_json(TunnelSessionId::from_i64(handle))))
        })
        .into_outcome()
    {
        Outcome::Ok(evidence) => evidence,
        Outcome::Err(err) => {
            log::error!("Tunnel forwarding evidence retrieval failed: {err}");
            throw_runtime_exception(
                &mut env,
                sanitize_error_message(&err.to_string(), "Tunnel forwarding evidence retrieval failed"),
            );
            std::ptr::null_mut()
        }
        Outcome::Panic(_) => {
            log::error!("Tunnel forwarding evidence retrieval panicked");
            std::ptr::null_mut()
        }
    }
}

#[cfg(test)]
pub(crate) fn tunnel_forwarding_evidence_panic_entry(mut env: EnvUnowned<'_>) -> jstring {
    android_support::init_android_logging("ripdpi-tunnel-native");
    match env
        .with_env(|_env| -> jni::errors::Result<jstring> { panic!("injected forwarding evidence panic") })
        .into_outcome()
    {
        Outcome::Ok(evidence) => evidence,
        Outcome::Err(err) => {
            log::error!("Tunnel forwarding evidence panic test failed unexpectedly: {err}");
            throw_runtime_exception(
                &mut env,
                sanitize_error_message(&err.to_string(), "Tunnel forwarding evidence retrieval failed"),
            );
            std::ptr::null_mut()
        }
        Outcome::Panic(_) => std::ptr::null_mut(),
    }
}

pub(crate) fn tunnel_icmp_ingress_packets_entry(env: EnvUnowned<'_>, handle: jlong) -> jlong {
    run_session_entry(env, "Tunnel ICMP ingress retrieval", 0, move |env| {
        session_value(env, session_icmp_ingress_packets(TunnelSessionId::from_i64(handle)), 0)
    })
}

pub(crate) fn tunnel_telemetry_entry(env: EnvUnowned<'_>, handle: jlong) -> jstring {
    run_session_entry(env, "Tunnel telemetry retrieval", std::ptr::null_mut(), move |env| {
        session_string(env, session_telemetry_json(TunnelSessionId::from_i64(handle)))
    })
}

pub(crate) fn tunnel_destroy_entry(env: EnvUnowned<'_>, handle: jlong) {
    run_session_entry(env, "Tunnel session destroy", (), move |env| {
        session_value(env, destroy_session(TunnelSessionId::from_i64(handle)), ());
    });
}

#[cfg(test)]
mod jni_tests;

#[cfg(test)]
mod tests {
    #[test]
    fn tunnel_exception_messages_match_contract_fixture() {
        use golden_test_support::assert_contract_fixture;
        use serde_json::json;

        // Document every exception message thrown by the tunnel JNI layer.
        // If a message changes, this fixture breaks and both sides must update.
        let messages = json!([
            {"message": "Invalid TUN file descriptor", "javaClass": "java.lang.IllegalArgumentException"},
            {"message": "Invalid tunnel config payload", "javaClass": "java.lang.IllegalArgumentException"},
            {"message": "Invalid tunnel handle", "javaClass": "java.lang.IllegalArgumentException"},
            {"message": "Unknown tunnel handle", "javaClass": "java.lang.IllegalArgumentException"},
            {"message": "Tunnel session is already starting", "javaClass": "java.lang.IllegalStateException"},
            {"message": "Tunnel session is already running", "javaClass": "java.lang.IllegalStateException"},
            {"message": "Tunnel session has been destroyed", "javaClass": "java.lang.IllegalStateException"},
            {"message": "Cannot destroy a starting tunnel session", "javaClass": "java.lang.IllegalStateException"},
            {"message": "Cannot destroy a running tunnel session", "javaClass": "java.lang.IllegalStateException"},
            {"message": "Tunnel session has already been destroyed", "javaClass": "java.lang.IllegalStateException"},
        ]);

        let actual = serde_json::to_string_pretty(&messages).expect("serialize");
        assert_contract_fixture("tunnel_exception_messages.json", &actual);
    }
}
