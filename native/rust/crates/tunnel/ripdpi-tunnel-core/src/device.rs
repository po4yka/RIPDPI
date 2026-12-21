#[cfg(not(target_os = "ios"))]
mod packet_fd;

#[cfg(not(target_os = "ios"))]
pub use packet_fd::PacketFd;
pub use ripdpi_packet_io::device::TunDevice;

impl ripdpi_packet_io::device::QueueDropObserver for crate::Stats {
    fn record_queue_drop(&self) {
        self.tun.record_fault(crate::stats::TunFault::QueueDrop);
    }
}
