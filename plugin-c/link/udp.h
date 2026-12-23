/* UDP ingest thread: GW3T listener on 0.0.0.0:42424 + HELLO/PONG replies. */
#ifndef PHONEWHEEL_UDP_H
#define PHONEWHEEL_UDP_H
#include "platform.h"

DWORD WINAPI udp_thread(LPVOID unused);
#endif /* PHONEWHEEL_UDP_H */
