/* Discovery beacon thread: broadcast on 42425 + answer DISCOVER probes. */
#ifndef PHONEWHEEL_BEACON_H
#define PHONEWHEEL_BEACON_H
#include "platform.h"

DWORD WINAPI beacon_thread(LPVOID unused);
#endif /* PHONEWHEEL_BEACON_H */
