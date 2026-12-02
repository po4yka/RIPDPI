use std::io;
use std::sync::{Arc, Mutex, Weak};

use ripdpi_dns_resolver::EncryptedDnsResolver;
use ripdpi_proxy_config::{NetworkSnapshot, ProxyEncryptedDnsContext, ProxyRuntimeContext, active_network_scope};

use super::build_resolver;
use crate::catalog::default_encrypted_dns_context;
use crate::policy::runtime_encrypted_dns_context_for_host_with_default;

#[derive(Default)]
pub struct ProxyDnsResolvers {
    active: Mutex<Vec<Weak<ScopedResolver>>>,
}

pub struct ProxyHostLookup<'a> {
    pub(super) host: &'a str,
    pub(super) scope: Arc<ScopedResolver>,
}

pub(super) struct ScopedResolver {
    pub(super) resolver: EncryptedDnsResolver,
    pub(super) context: ProxyEncryptedDnsContext,
    pub(super) network_scope: Option<String>,
    network: Option<NetworkSnapshot>,
    protect_path: Option<String>,
}

impl ProxyDnsResolvers {
    pub fn for_host<'a>(
        &self,
        host: &'a str,
        runtime_context: Option<&ProxyRuntimeContext>,
        protect_path: Option<&str>,
        network: Option<NetworkSnapshot>,
    ) -> io::Result<ProxyHostLookup<'a>> {
        self.for_host_with_default(host, runtime_context, protect_path, network, default_encrypted_dns_context)
    }

    pub(super) fn for_host_with_default<'a>(
        &self,
        host: &'a str,
        runtime_context: Option<&ProxyRuntimeContext>,
        protect_path: Option<&str>,
        network: Option<NetworkSnapshot>,
        default_context: impl FnOnce() -> ProxyEncryptedDnsContext,
    ) -> io::Result<ProxyHostLookup<'a>> {
        let network_scope = active_network_scope();
        let context = runtime_encrypted_dns_context_for_host_with_default(
            host,
            runtime_context,
            network_scope.as_deref(),
            default_context,
        );
        let mut active = self.active.lock().unwrap_or_else(std::sync::PoisonError::into_inner);
        active.retain(|resolver| resolver.strong_count() > 0);
        if let Some(existing) = active.iter().filter_map(Weak::upgrade).find(|entry| {
            entry.context == context
                && entry.protect_path.as_deref() == protect_path
                && entry.network == network
                && entry.network_scope == network_scope
        }) {
            return Ok(ProxyHostLookup { host, scope: existing });
        }
        let resolver = build_resolver(&context, protect_path)?;
        let owned = Arc::new(ScopedResolver {
            resolver,
            context,
            network_scope,
            network,
            protect_path: protect_path.map(str::to_owned),
        });
        active.push(Arc::downgrade(&owned));
        Ok(ProxyHostLookup { host, scope: owned })
    }
}
