/* Shared runtime state: the phone link snapshot, the lock guarding it, and
 * the fatal/stop flags. Owner: state.c.
 *
 * `pw_stop` is set by the SCS plugin shutdown path so the UDP/beacon worker
 * threads can exit promptly (the standalone bridge exe never sets it). */
#ifndef PHONEWHEEL_STATE_H
#define PHONEWHEEL_STATE_H
#include "platform.h"

#ifdef __cplusplus
extern "C" {
#endif

typedef struct {
    double steer, thr, brk;
    unsigned btn;
    int rtt;
    long long ts, last_ts;
    ULONGLONG seen;
    unsigned long long pkts;
    char ip[46];
} InState;

extern CRITICAL_SECTION lock;
extern InState in;                 /* written by the UDP thread under `lock` */
extern volatile LONG fatal;        /* set on bind failure; main() exits */
extern volatile LONG pw_stop;      /* set by the plugin to stop the workers */

void state_init(void);             /* InitializeCriticalSectionAndSpinCount(&lock, 4000) */
#ifdef __cplusplus
}
#endif
#endif /* PHONEWHEEL_STATE_H */
