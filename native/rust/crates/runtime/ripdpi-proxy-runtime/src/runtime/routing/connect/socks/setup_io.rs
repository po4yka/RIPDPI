use std::io::{self, Read, Write};
use std::net::TcpStream;
use std::time::{Duration, Instant};

pub(super) struct SocksSetupIo<'a> {
    stream: &'a mut TcpStream,
    deadline: Option<Instant>,
    cancelled: Option<&'a dyn Fn() -> bool>,
}

impl<'a> SocksSetupIo<'a> {
    pub(super) fn new(
        stream: &'a mut TcpStream,
        deadline: Option<Instant>,
        cancelled: Option<&'a dyn Fn() -> bool>,
    ) -> Self {
        Self { stream, deadline, cancelled }
    }

    pub(super) fn check_deadline(&self) -> io::Result<()> {
        self.remaining().map(|_| ())
    }

    fn remaining(&self) -> io::Result<Option<Duration>> {
        if self.cancelled.is_some_and(|stop| stop()) {
            return Err(io::Error::new(io::ErrorKind::ConnectionAborted, "upstream SOCKS setup cancelled"));
        }
        self.deadline
            .map(|deadline| {
                deadline
                    .checked_duration_since(Instant::now())
                    .filter(|duration| !duration.is_zero())
                    .ok_or_else(|| io::Error::new(io::ErrorKind::TimedOut, "upstream SOCKS setup timed out"))
            })
            .transpose()
    }
    fn exchange<T>(&mut self, mut op: impl FnMut(&mut TcpStream, Option<Duration>) -> io::Result<T>) -> io::Result<T> {
        let interval = Duration::from_millis(25);
        loop {
            let remaining = self.remaining()?;
            let timeout =
                if self.cancelled.is_some() { Some(remaining.unwrap_or(interval).min(interval)) } else { remaining };
            let result = op(self.stream, timeout);
            self.check_deadline()?;
            match result {
                Err(err)
                    if self.cancelled.is_some()
                        && matches!(err.kind(), io::ErrorKind::TimedOut | io::ErrorKind::WouldBlock) => {}
                other => return other,
            }
        }
    }
}

impl Read for SocksSetupIo<'_> {
    fn read(&mut self, bytes: &mut [u8]) -> io::Result<usize> {
        self.exchange(|stream, timeout| {
            stream.set_read_timeout(timeout)?;
            stream.read(bytes)
        })
    }
}

impl Write for SocksSetupIo<'_> {
    fn write(&mut self, bytes: &[u8]) -> io::Result<usize> {
        self.exchange(|stream, timeout| {
            stream.set_write_timeout(timeout)?;
            stream.write(bytes)
        })
    }

    fn flush(&mut self) -> io::Result<()> {
        self.check_deadline()?;
        self.stream.flush()
    }
}
