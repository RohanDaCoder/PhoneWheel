/* GW3T ingest: length/magic/version gate (fail closed), flush handling,
 * stale-packet drop, then update the shared link state for the per-frame
 * input pull (no push hooks — the game polls the snapshot). */
#include "protocol.h"
#include "state.h"
#include "log.h"
#include "util.h"

Ack ingest(const char *s, int n) {
    Ack a = {0, -1, 0};
    if (n != PKT_LEN) return a;
    Bin b; memcpy(&b, s, sizeof b);
    if (memcmp(b.magic, "GW3T", 4) || b.proto != PROTO_VER) {
        static char rej_ip[46] = ""; static int rej_proto = -99;
        if (strcmp(rej_ip, in.ip) || rej_proto != b.proto) {
            snprintf(rej_ip, sizeof rej_ip, "%s", in.ip); rej_proto = b.proto;
            logmsg("[udp] rejected incompatible client (proto=%d from %s, need %d)", b.proto, in.ip, PROTO_VER);
        }
        return a;
    }
    EnterCriticalSection(&lock);
    if (b.flags & 1) {                              /* flush: immediate release */
        in.steer = in.thr = in.brk = 0; in.btn = 0; in.rtt = 0; in.seen = 0; in.ts = -1;
        in.last_ts = b.ts;
    } else if (b.ts >= in.last_ts) {                /* drop stale/reordered */
        in.last_ts = in.ts = b.ts;
        in.steer = clampd(b.steer, -1, 1);
        in.thr = clampd(b.thr, 0, 1);
        in.brk = clampd(b.brk, 0, 1);
        in.btn = b.btn & ((1u << B_COUNT) - 1);
        in.rtt = b.rtt;
        in.seen = GetTickCount64();
        in.pkts++;
        a = (Ack){1, in.ts, in.pkts};
    }
    LeaveCriticalSection(&lock);
    return a;
}

int pong(Ack a, char *m, size_t cap) {
    return (a.ok && a.n % 3 == 0 && a.ts >= 0) ? snprintf(m, cap, "PONG %lld\n", a.ts) : 0;
}
