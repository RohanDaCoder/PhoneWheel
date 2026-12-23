/* GW3T wire protocol v3: ports, packet layout, version gate, button bits. */
#ifndef PHONEWHEEL_PROTOCOL_H
#define PHONEWHEEL_PROTOCOL_H
#include "platform.h"

#ifdef __cplusplus
extern "C" {
#endif

enum { PORT = 42424, BEACON_PORT = 42425, TIMEOUT_MS = 300, PKT_LEN = 36 };
#define PROTO_VER 3
#define BRIDGE_VER "1.0"

/* Backend token in the HELLO/beacon text (display-only on the phone):
 * "VJOY" for the standalone bridge exe, "SCS" for the in-game plugin DLL. */
extern const char *BRIDGE_MODE;

/* Button bit indices in the packet's btn mask (mirror of the phone's Protocol B_*). */
enum { B_IL, B_IR, B_HZ, B_HORN, B_LIGHTS, B_DIP, B_CAM1, B_CAM2, B_CAM3, B_HB, B_F5, B_COUNT };

/* wire (little-endian): "GW3T" u32 seq | i64 ts_ms | f32 steer[-1,1] thr[0,1] brk[0,1] | u32 btn | u16 rtt | u8 flags | u8 proto */
#pragma pack(push, 1)
typedef struct { char magic[4]; uint32_t seq; int64_t ts; float steer, thr, brk; uint32_t btn; uint16_t rtt; uint8_t flags, proto; } Bin;
#pragma pack(pop)
#ifdef __cplusplus
static_assert(sizeof(Bin) == PKT_LEN, "wire layout");
#else
_Static_assert(sizeof(Bin) == PKT_LEN, "wire layout");
#endif

typedef struct { int ok; long long ts; unsigned long long n; } Ack;

/* Validate one datagram and fold it into the shared link state (takes `lock`). */
Ack ingest(const char *s, int n);
/* PONG ack text for every 3rd accepted packet, else nothing. */
int pong(Ack a, char *m, size_t cap);
#ifdef __cplusplus
}
#endif
#endif /* PHONEWHEEL_PROTOCOL_H */
