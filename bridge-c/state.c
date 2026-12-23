#include "state.h"

CRITICAL_SECTION lock;
InState in = { .ts = -1, .last_ts = -1, .ip = "-" };
volatile LONG fatal;
volatile LONG pw_stop;

void state_init(void) { InitializeCriticalSectionAndSpinCount(&lock, 4000); }
