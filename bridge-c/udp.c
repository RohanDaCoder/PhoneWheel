#include "udp.h"
#include "protocol.h"
#include "state.h"
#include "telemetry.h"
#include "console.h"

DWORD WINAPI udp_thread(LPVOID unused) {
    (void)unused;
    SetThreadPriority(GetCurrentThread(), THREAD_PRIORITY_HIGHEST);
    SOCKET s = socket(AF_INET, SOCK_DGRAM, IPPROTO_UDP);
    int rb = 1 << 18;
    setsockopt(s, SOL_SOCKET, SO_RCVBUF, (const char *)&rb, sizeof rb);
    BOOL off = FALSE; DWORD br;
    WSAIoctl(s, SIO_UDP_CONNRESET, &off, sizeof off, NULL, 0, &br, NULL, NULL);
    u_long nb = 1; ioctlsocket(s, FIONBIO, &nb);
    struct sockaddr_in a = {0};
    a.sin_family = AF_INET; a.sin_addr.s_addr = INADDR_ANY; a.sin_port = htons(PORT);
    if (bind(s, (struct sockaddr *)&a, sizeof a)) { logmsg("[udp] bind failed"); fatal = 1; return 1; }
    logmsg("[udp] listening 0.0.0.0:%d", PORT);
    char buf[2048], m[128];
    ULONGLONG hello = 0;
    for (;;) {
        WSAPOLLFD pfd = { s, POLLIN, 0 };
        if (WSAPoll(&pfd, 1, 250) <= 0) {
            if (pw_stop) break;                      /* plugin shutdown: wake even without traffic */
            continue;
        }
        int n = 0; struct sockaddr_in from; int fl = sizeof from;
        for (;;) {                                  /* drain to newest: latest state wins */
            struct sockaddr_in f2; int fl2 = sizeof f2;
            int k = recvfrom(s, buf, sizeof buf - 1, 0, (struct sockaddr *)&f2, &fl2);
            if (k <= 0) break;
            n = k; from = f2; fl = fl2;
        }
        if (n <= 0) { if (pw_stop) break; continue; }
        buf[n] = 0;
        char ip[46]; inet_ntop(AF_INET, &from.sin_addr, ip, sizeof ip);
        EnterCriticalSection(&lock);
        int fresh = strcmp(ip, "127.0.0.1") && strcmp(in.ip, ip);
        if (fresh) snprintf(in.ip, sizeof in.ip, "%s", ip);
        LeaveCriticalSection(&lock);
        if (fresh) logmsg("[udp] phone at %s", ip);
        Ack a = ingest(buf, n);
        ULONGLONG now = GetTickCount64();
        if (now - hello > 900) {
            hello = now;
            int l = snprintf(m, sizeof m, "HELLO %s %ld %d %s %ld %ld %.0f %.0f %.2f %.0f\n", BRIDGE_MODE, speed_kmh, PROTO_VER, BRIDGE_VER, tel_available, tel_flags, (double)tel_fuel, (double)tel_fuelcap, (double)tel_fuelcons, (double)tel_route_m);
            sendto(s, m, l, 0, (struct sockaddr *)&from, fl);
        }
        int l = pong(a, m, sizeof m);
        if (l) sendto(s, m, l, 0, (struct sockaddr *)&from, fl);
    }
    closesocket(s);
    return 0;
}
