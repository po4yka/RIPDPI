#![forbid(unsafe_code)]

mod entry;
mod entry_dispatch;

pub use entry::{connect_ech_entry, execute_entry};
