#![forbid(unsafe_code)]

pub mod classification;
pub mod observations;

pub(crate) mod candidates {
    pub use ripdpi_diagnostics_candidates::candidates::*;
}

pub(crate) use ripdpi_diagnostics_contracts::types;

pub mod wire {
    pub use ripdpi_diagnostics_contracts::wire::{
        DIAGNOSTICS_ENGINE_SCHEMA_VERSION, EngineObservationWire, EngineProbeResultWire, EngineProbeTaskFamily,
        EngineProbeTaskWire, EngineProgressWire, EngineScanReportWire, EngineScanRequestWire,
        ResolverRecommendationWire,
    };
}
