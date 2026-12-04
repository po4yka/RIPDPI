use base64::Engine;
use std::path::Path;

pub fn apply_encoded_global_shared_priors(manifest_bytes: &[u8], priors_b64: &str, watermark_path: &Path) -> String {
    match base64::engine::general_purpose::STANDARD.decode(priors_b64.trim()) {
        Ok(bytes) => {
            match crate::apply_global_shared_priors_with_embedded_key(manifest_bytes, &bytes, watermark_path) {
                Ok(count) => serde_json::json!({
                    "ok": true,
                    "count": count,
                    "threatCount": crate::global_protocol_threat_priors_len(),
                })
                .to_string(),
                Err(err) => serde_json::json!({"ok": false, "error": err.to_string()}).to_string(),
            }
        }
        Err(err) => serde_json::json!({"ok": false, "error": format!("invalid base64: {err}")}).to_string(),
    }
}
