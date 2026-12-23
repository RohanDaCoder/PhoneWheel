/* Console output: --console logging + the single-line live status renderer. */
#ifndef PHONEWHEEL_CONSOLE_H
#define PHONEWHEEL_CONSOLE_H
#include "platform.h"

#ifdef __cplusplus
extern "C" {
#endif

extern int console;   /* --console flag given */
extern int tty;       /* stdout is an interactive terminal (VT sequences ok) */

typedef struct { double steer, thr, brk; unsigned btn; int conn, rtt; unsigned long long pkts; } Snap;

Snap snap_locked(void);           /* read `in` (caller holds `lock`) */
void draw_status(const Snap *s);  /* redraw the live status line */
void logmsg(const char *fmt, ...);
#ifdef __cplusplus
}
#endif
#endif /* PHONEWHEEL_CONSOLE_H */
