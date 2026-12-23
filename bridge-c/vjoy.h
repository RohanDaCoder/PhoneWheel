/* vJoy Device 1 client: discovery, ownership check, and the output engine
 * (shared link state -> axes/buttons). Owner: vjoy.c. */
#ifndef PHONEWHEEL_VJOY_H
#define PHONEWHEEL_VJOY_H
#include "platform.h"

#ifdef __cplusplus
extern "C" {
#endif

enum { DEV = 1 };
enum { VJ_OK, VJ_BUSY, VJ_NO_DRIVER, VJ_NO_DEVICE };

int  vjoy_try_open(void);     /* open + reset + neutral push; returns status above */
void vjoy_close(void);        /* close the device handle (Ctrl+C path) */
void apply_locked(void);      /* write `in` to vJoy (caller holds `lock`) */
void release_locked(void);    /* zero axes/buttons (caller holds `lock`) */
#ifdef __cplusplus
}
#endif
#endif /* PHONEWHEEL_VJOY_H */
