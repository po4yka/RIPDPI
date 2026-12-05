#![forbid(unsafe_code)]

pub mod candidates;

pub mod dns {
    pub use ripdpi_diagnostics_dns::dns::*;
}

pub(crate) use ripdpi_diagnostics_contracts::types;

pub mod wire {
    pub use ripdpi_diagnostics_contracts::wire::{
        DIAGNOSTICS_ENGINE_SCHEMA_VERSION, EngineObservationWire, EngineProbeResultWire, EngineProbeTaskFamily,
        EngineProbeTaskWire, EngineProgressWire, EngineScanReportWire, EngineScanRequestWire,
        ResolverRecommendationWire,
    };
}

#[cfg(test)]
mod candidates_tests;
