#pragma once
#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

/* Pass a NUL-terminated IPv4 or IPv6 address. Zero means startup failed. */
uint64_t ripdpi_start(const char *server, uint16_t port);
/* Each string must be valid, NUL-terminated UTF-8 until return. Supply the
   TLS name separately from the numeric route. Pass NULL for the default
   trust store. A non-null PEM adds a caller-trusted certificate. */
uint64_t ripdpi_start_trojan(const char *server, uint16_t port, const char *server_name,
                             const char *password, const char *root_pem);
/* Pass a canonical encrypted endpoint and bootstrap IPs. Use NULL for all
   credentials for SOCKS5. The string lifetime rules above apply. */
uint64_t ripdpi_start_secure(const char *server, uint16_t port, const char *dns,
                             const char *server_name, const char *password, const char *root_pem);
/* Use separate blocking queues. Keep buffers valid for the entire call.
   Read requires exclusive access to at least 1500 initialized bytes.
   Write accepts one IP packet up to 1500 bytes. Both return a byte count
   or -1 on failure or closure. No pointer is retained. */
int32_t ripdpi_read(uint64_t handle, uint8_t *output, size_t capacity);
int32_t ripdpi_write(uint64_t handle, const uint8_t *packet, size_t length);
/* Return the current engine queue drop count, or UINT64_MAX for a stale handle. */
uint64_t ripdpi_queue_drops(uint64_t handle);
/* Snapshot for this worker only. Zero count means no failure or a retired handle.
   Codes: 1 denied, 2 relay mismatch, 3 setup timeout, 4 other setup failure,
   5 control closed. Time is in milliseconds since the Unix epoch. */
typedef struct {
    uint64_t count;
    uint64_t at_millis;
    uint32_t code;
} RipdpiUdpFailure;
RipdpiUdpFailure ripdpi_udp_failure(uint64_t handle);
/* Retire the handle, wake pending I/O and join the worker. Returns 0 or -1. */
int32_t ripdpi_stop(uint64_t handle);

#ifdef __cplusplus
}
#endif
