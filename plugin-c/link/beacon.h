/* Discovery beacon thread: broadcast on 42425 + answer DISCOVER probes. */
#ifndef PHONEWHEEL_BEACON_H
#define PHONEWHEEL_BEACON_H
#include "platform.h"

#ifdef __cplusplus
extern "C" {
#endif

DWORD WINAPI beacon_thread(LPVOID unused);
#ifdef __cplusplus
}
#endif
#endif /* PHONEWHEEL_BEACON_H */
