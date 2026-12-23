/* Shared runtime state: the phone link snapshot, its seqlock publication,
 * and the fatal/stop flags. Owner: state.c.
 *
 * The UDP worker is the only writer while the workers run (game-thread
 * writes happen only before the worker starts / after it joins, inside
 * workers_start/workers_stop). Readers on the game main thread (the
 * per-frame input pull) copy the state lock-free via in_snapshot().
 *
 * `pw_stop` is set by the plugin shutdown path so the UDP/beacon worker
 * threads can exit promptly (and as a last resort on DLL_PROCESS_DETACH). */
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

extern InState in;                 /* writer side only: the UDP worker */
extern volatile LONG fatal;        /* set on bind failure */
extern volatile LONG pw_stop;      /* set by the plugin to stop the workers */

/* Writer (UDP thread): bracket `in` mutations; readers retry while the
 * sequence is odd or changed under them. */
void in_write_begin(void);
void in_write_end(void);
/* Lock-free consistent copy of the link state (game main thread). */
InState in_snapshot(void);
#ifdef __cplusplus
}
#endif
#endif /* PHONEWHEEL_STATE_H */
