pub(crate) use ripdpi_proxy_runtime_adapter::desync_platform::{
    DesyncSendRequest, EvolutionAttempt, FakeTtlAttempt, OutboundSendError, OutboundSendOutcome, PcapHook,
    TcpDesyncExecutionContext, TcpDesyncExecutor, TcpExecutionDisposition, TcpExecutionReceipt, TcpFallbackReason,
    TcpOffsetMarkerBase, TcpStrategyFamily, TcpTerminalReason, send_tcp_desync_payload,
};
pub(crate) use ripdpi_proxy_runtime_adapter::udp_desync::{
    UdpActionExecContext, UdpDesyncAction, UdpDesyncPlan, UdpDesyncPlanContext, UdpDesyncPlanRequest, UdpDesyncPlanner,
    UdpExecutionError, UdpExecutionOutcome, execute_udp_actions, execute_udp_payload_plan,
    plan_udp_actions_for_runtime,
};

use ripdpi_proxy_runtime_adapter::desync_platform::tcp_desync_executor;
use ripdpi_proxy_runtime_adapter::model::config::RuntimeConfig;
use ripdpi_proxy_runtime_adapter::udp_desync::udp_desync_planner;

pub(in crate::runtime) struct RuntimeDesyncProjection {
    pub(in crate::runtime) tcp_desync_executor: TcpDesyncExecutor,
    pub(in crate::runtime) udp_desync_planner: UdpDesyncPlanner,
}

pub(in crate::runtime::state) fn runtime_desync_projection(config: &RuntimeConfig) -> RuntimeDesyncProjection {
    RuntimeDesyncProjection {
        tcp_desync_executor: tcp_desync_executor(config),
        udp_desync_planner: udp_desync_planner(config),
    }
}
