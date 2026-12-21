#include "timer.h"
#include "console.h"
#include "state.h"
#include "telemetry.h"
#include "vjoy.h"

DWORD WINAPI timer_thread(LPVOID unused) {   /* failsafe + console + telemetry */
    (void)unused;
    unsigned tick = 0;
    for (;; Sleep(100)) {
        Snap s = {0};
        EnterCriticalSection(&lock);
        apply_locked();
        if (tty) s = snap_locked();
        LeaveCriticalSection(&lock);
        if (tty) draw_status(&s);
        telemetry_tick(++tick);
    }
    return 0;
}
