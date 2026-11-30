mod cache;
mod direct_binding;
mod parsed;
mod split;
mod wire;

pub(crate) use cache::{DnsCache, DnsRewriteResult, servfail_response};
pub use direct_binding::{
    DirectDnsBinderGeneration, DirectDnsSocketBinder, register_direct_dns_socket_binder,
    unregister_direct_dns_socket_binder_if,
};
#[cfg(test)]
pub(crate) use direct_binding::{TEST_BINDER_LOCK, register_test_direct_dns_socket_binder};
pub(crate) use direct_binding::{
    bind_direct_dns_socket, current_direct_dns_generation, is_direct_dns_generation_current,
};
pub(crate) use split::{DnsPolicyPlane, SplitDnsPolicy};
pub(crate) use wire::{dns_query_name, parse_dns_query};
