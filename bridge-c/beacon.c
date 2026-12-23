#include "beacon.h"
#include "protocol.h"
#include "state.h"
#include "console.h"

DWORD WINAPI beacon_thread(LPVOID unused) {
    (void)unused;
    SOCKET s = socket(AF_INET, SOCK_DGRAM, IPPROTO_UDP);
    BOOL yes = TRUE;
    setsockopt(s, SOL_SOCKET, SO_BROADCAST, (const char *)&yes, sizeof yes);
    DWORD tv = 200;
    setsockopt(s, SOL_SOCKET, SO_RCVTIMEO, (const char *)&tv, sizeof tv);
    struct sockaddr_in a = {0};
    a.sin_family = AF_INET; a.sin_addr.s_addr = INADDR_ANY; a.sin_port = htons(BEACON_PORT);
    if (bind(s, (struct sockaddr *)&a, sizeof a)) { logmsg("[beacon] bind failed"); fatal = 1; return 1; }
    logmsg("[beacon] udp/%d discovery", BEACON_PORT);
    struct sockaddr_in bc = {0};
    bc.sin_family = AF_INET; bc.sin_addr.s_addr = INADDR_BROADCAST; bc.sin_port = htons(BEACON_PORT);
    char buf[128], m[64];
    ULONGLONG last = 0;
    for (;;) {
        if (pw_stop) break;                          /* plugin shutdown */
        int l = snprintf(m, sizeof m, "PHONEWHEEL_BRIDGE %d %s %d %s", PORT, BRIDGE_MODE, PROTO_VER, BRIDGE_VER);
        ULONGLONG now = GetTickCount64();
        if (now - last >= 1000) { last = now; sendto(s, m, l, 0, (struct sockaddr *)&bc, sizeof bc); }
        struct sockaddr_in from; int fl = sizeof from;
        int n = recvfrom(s, buf, sizeof buf - 1, 0, (struct sockaddr *)&from, &fl);
        if (n >= 8 && !memcmp(buf, "DISCOVER", 8)) sendto(s, m, l, 0, (struct sockaddr *)&from, fl);
    }
    closesocket(s);
    return 0;
}
