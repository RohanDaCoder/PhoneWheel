#include "state.h"

InState in = { .ts = -1, .last_ts = -1, .ip = "-" };
volatile LONG fatal;
volatile LONG pw_stop;

/* Seqlock publication of `in`: odd = write in progress, even = stable.
 * InterlockedIncrement/CompareExchange give the full compiler+CPU fences;
 * x86 does not reorder loads past loads or stores past stores, so the
 * bracketed struct copy is sound. The write sections are plain memory
 * writes (no syscalls), so the odd window lasts nanoseconds. */
static volatile LONG in_seq;

void in_write_begin(void) { InterlockedIncrement(&in_seq); }
void in_write_end(void) { InterlockedIncrement(&in_seq); }

InState in_snapshot(void) {
    for (;;) {
        /* acquire-style read: a no-op exchange unless the value is 0 */
        const LONG s1 = InterlockedCompareExchange(&in_seq, 0, 0);
        if (s1 & 1) continue;                    /* write in flight */
        const InState copy = in;
        if (InterlockedCompareExchange(&in_seq, 0, 0) == s1) return copy;
    }                                            /* changed under us: retry */
}
