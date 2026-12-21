/* 100 ms housekeeping thread: failsafe re-apply, status line redraw, telemetry poll. */
#ifndef PHONEWHEEL_TIMER_H
#define PHONEWHEEL_TIMER_H
#include "platform.h"

DWORD WINAPI timer_thread(LPVOID unused);
#endif /* PHONEWHEEL_TIMER_H */
