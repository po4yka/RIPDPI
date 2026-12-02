# Design

Task ID: `DGN-1796219181826371`

The download counts response body bytes. The HEAD train counts complete HTTP/1 request and response header blocks. Each attempt records elapsed time separately for send and receive. Missing evidence stays unknown.

Capture the network scope before the first attempt. On an eligible interruption, retry the same target on a fresh connection. Preserve the target IP, authority, transport and request parameters. Compare the received representation for downloads and the completed request prefix for trains. Bound both the retry and the independent control. A successful control requires a distinct peer and a complete 32 KiB HTTPS response. Changes of network or target, unavailable controls and incomparable retries give an inconclusive result. Cancellation stops further requests.

Keep raw measurements and the comparison result separate. The comparison cannot establish who caused the interruption.
