#ifndef RIPDPI_IOS_PROOF_H
#define RIPDPI_IOS_PROOF_H

#include <stddef.h>
#include <stdint.h>

#define RIPDPI_OK 0
#define RIPDPI_INVALID_ARGUMENT 1
#define RIPDPI_CONNECT_FAILED 2
#define RIPDPI_IO_FAILED 3
#define RIPDPI_TIMED_OUT 4
#define RIPDPI_INVALID_SESSION 5
#define RIPDPI_PANIC 6

/*
 * Every function returns one of the codes above. On failure a non-null out_error receives a
 * message that the caller frees with ripdpi_string_free; on success it receives NULL.
 * One session serves one call at a time; a second thread waits for the first call, then each call
 * blocks for at most timeout_ms. A timeout_ms of 0 fails any call that cannot finish at once.
 * A read or write that fails or times out closes the session, because the stream position is then
 * unknown. Pointer arguments must not be NULL unless stated. Do not call from a thread that runs
 * an async runtime. RIPDPI_PANIC needs a build with panic=unwind; a panic=abort build aborts.
 */

/* root_certificate_pem is NULL for the system roots. target_host is an IP address or a domain.
 * out_session is unchanged on failure. */
int32_t ripdpi_trojan_connect(const char *server_host, uint16_t server_port, const char *server_name,
                              const char *password, const char *root_certificate_pem,
                              const char *target_host, uint16_t target_port, uint32_t timeout_ms,
                              uint64_t *out_session, char **out_error);

int32_t ripdpi_trojan_write(uint64_t session, const uint8_t *data, size_t len, char **out_error);

/* buffer must hold len initialized bytes. */
int32_t ripdpi_trojan_read_exact(uint64_t session, uint8_t *buffer, size_t len, char **out_error);

int32_t ripdpi_trojan_close(uint64_t session);

void ripdpi_string_free(char *message);

#endif
