/* Shared runtime state: the phone link snapshot, the lock guarding it, and
 * the fatal flag that stops the main loop. Owner: state.c. */
#ifndef PHONEWHEEL_STATE_H
#define PHONEWHEEL_STATE_H
#include "platform.h"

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

void state_init(void);             /* InitializeCriticalSectionAndSpinCount(&lock, 4000) */
#endif /* PHONEWHEEL_STATE_H */
