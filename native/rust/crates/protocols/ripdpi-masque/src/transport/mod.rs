use tokio::io::{AsyncRead, AsyncWrite};

pub(crate) mod h2;
pub(crate) mod h3;
pub(crate) mod tls;
pub(crate) mod url;

pub trait AsyncIo: AsyncRead + AsyncWrite + Unpin + Send {}
impl<T> AsyncIo for T where T: AsyncRead + AsyncWrite + Unpin + Send {}
