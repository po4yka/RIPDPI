use std::io;

use crate::auth::provider_adapter::build_static_auth_header;
use crate::auth::{AuthHeader, PrivacyPassProviderRequest, PrivacyPassProviderResponse};
use crate::client::MasqueClientInner;
use crate::config::MasqueAuthMode;
use crate::response::AttemptError;

impl MasqueClientInner {
    pub(crate) async fn request_auth_header(&self) -> io::Result<Option<AuthHeader>> {
        if self.config.effective_auth_mode() == MasqueAuthMode::PrivacyPass {
            return Ok(self.cached_privacy_pass_header().await);
        }
        build_static_auth_header(&self.config)
    }

    /// Runs `attempt` with `auth_header`. When the proxy answers with a
    /// Privacy Pass challenge, fetches a token for the proxy and runs `attempt`
    /// once more with it (RFC 9577 2.1). The provider never sees the target.
    ///
    /// # Cancel safety
    ///
    /// Cancel-safe: each attempt owns its connection; dropping this future
    /// drops the attempt in flight. A fetched token that is not yet used is lost.
    pub(crate) async fn attempt_with_privacy_pass_retry<T, F, Fut>(
        &self,
        auth_header: Option<AuthHeader>,
        mut attempt: F,
    ) -> io::Result<T>
    where
        F: FnMut(Option<AuthHeader>) -> Fut,
        Fut: Future<Output = Result<T, AttemptError>>,
    {
        let challenge = match attempt(auth_header).await {
            Ok(value) => return Ok(value),
            Err(AttemptError::Io(error)) => return Err(error),
            Err(AttemptError::PrivacyPassChallenge(challenge)) => challenge,
        };
        let retry_header = self.fetch_privacy_pass_header(&challenge).await?;
        match attempt(Some(retry_header)).await {
            Ok(value) => Ok(value),
            Err(AttemptError::Io(error)) => Err(error),
            Err(AttemptError::PrivacyPassChallenge(_)) => Err(io::Error::new(
                io::ErrorKind::PermissionDenied,
                "MASQUE proxy requested Privacy Pass credentials again after retry",
            )),
        }
    }

    pub(crate) async fn cached_privacy_pass_header(&self) -> Option<AuthHeader> {
        if self.config.effective_auth_mode() != MasqueAuthMode::PrivacyPass {
            return None;
        }

        self.privacy_pass_cache.lock().await.pop()
    }

    pub(crate) async fn fetch_privacy_pass_header(&self, challenge_header: &str) -> io::Result<AuthHeader> {
        if self.config.effective_auth_mode() != MasqueAuthMode::PrivacyPass {
            return Err(io::Error::new(
                io::ErrorKind::PermissionDenied,
                "Privacy Pass retry requested while MASQUE auth mode is not privacy_pass",
            ));
        }

        let provider_url =
            self.config.privacy_pass_provider_url.as_ref().filter(|value| !value.trim().is_empty()).ok_or_else(
                || {
                    io::Error::new(
                        io::ErrorKind::InvalidInput,
                        "MASQUE privacy_pass mode requires a deployer-supplied token provider URL",
                    )
                },
            )?;

        let mut request = self.provider_client.post(provider_url).json(&PrivacyPassProviderRequest {
            proxy_url: self.config.url.clone(),
            challenge_header: challenge_header.to_string(),
        });
        if let Some(token) =
            self.config.privacy_pass_provider_auth_token.as_ref().filter(|value| !value.trim().is_empty())
        {
            request = request.bearer_auth(token);
        }

        let response = request.send().await.map_err(|error| {
            io::Error::other(format!("Privacy Pass provider request failed: {}", error.without_url()))
        })?;
        if !response.status().is_success() {
            return Err(io::Error::new(
                io::ErrorKind::PermissionDenied,
                format!("Privacy Pass provider returned {}", response.status()),
            ));
        }

        let response: PrivacyPassProviderResponse = response.json().await.map_err(|error| {
            io::Error::new(
                io::ErrorKind::InvalidData,
                format!("invalid Privacy Pass provider body: {}", error.without_url()),
            )
        })?;
        let expires_at_epoch_ms = response.expires_at_epoch_ms;
        let mut headers = response.into_headers();
        if headers.is_empty() {
            return Err(io::Error::new(
                io::ErrorKind::InvalidData,
                "Privacy Pass provider returned no authorization headers",
            ));
        }

        let mut cache = self.privacy_pass_cache.lock().await;
        cache.extend(std::mem::take(&mut headers), expires_at_epoch_ms);
        cache.pop().ok_or_else(|| io::Error::new(io::ErrorKind::InvalidData, "Privacy Pass provider cache was empty"))
    }
}
