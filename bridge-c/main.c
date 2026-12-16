/*
 * ETS2 Gyro Wheel bridge (C rewrite)
 * phone --UDP/TCP 42424--> this --> vJoy (preferred) / SendInput keyboard fallback | dry
 *        UDP beacon 42425 (LAN auto-discovery). No HTTP server.
 * Build: gcc -O2 -std=c11 -Wall -Wextra -o gyrowheel-bridge-c.exe main.c -lws2_32 -lm
 * Usage: gyrowheel-bridge-c.exe [--mode vjoy|keyboard|dry]
 */
#define WIN32_LEAN_AND_MEAN
#include <winsock2.h>
#include <ws2tcpip.h>
#include <windows.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <ctype.h>
#include <math.h>
#include <time.h>

/* ---------------- tunables (mirror bridge/config.json) ---------------- */
static const double CFG_SENS = 0.75, CFG_DEADZONE = 3.0, CFG_MAXDEG = 45.0;
static const double SMOOTH_ALPHA = 0.4;
static const int PORT = 42424, BEACON_PORT = 42425;

/* buttons: index, phone key, vJoy button id */
enum { B_IL, B_IR, B_HZ, B_HORN, B_LIGHTS, B_DIP, B_CAM1, B_CAM2, B_CAM3, B_HB, B_F5, B_COUNT };
static const char *BTN_NAMES[B_COUNT] = {"il","ir","hz","horn","lights","dip","cam1","cam2","cam3","hb","f5"};
/* CAMs reuse freed <=8 slots (cam1=old handbrake 1, cam2=old gearDn/wiper 7, cam3=old hz 8).
   hz has its own button 9 (needs vJoyConf button count >8 to register; raise it to 32). */
static const int BTN_VJOY[B_COUNT]    = {2, 3, 9, 4, 5, 6, 1, 7, 8, 10, 11};

/* ---------------- state (guarded by g_lock) ---------------- */
static CRITICAL_SECTION g_lock;
static double raw_steer = 0, raw_thr = 0, raw_brk = 0;
static int    raw_btn[B_COUNT] = {0};
static long long last_ts = -1, raw_ts = -1;
static int    raw_rtt = 0;
static double center_offset = 0, smoothed = 0;
static int raw_touch = 0; /* TOUCH mode packet: skip deadzone/center-offset */
static ULONGLONG last_seen = 0;
static unsigned long long pkt_count = 0;
static char phone_ip[64] = "-";
static char last_transport[24] = "-";
static int center_requested = 0;
static volatile long g_speed_kmh = 0; /* from ETS2 shared-memory telemetry plugin (offset 24, rev 5) */
static volatile int fatal_error = 0; /* listener bind failure: main exits non-zero */

static int backend = 0; /* 0=vjoy 1=keyboard 2=dry */
static const char *backend_name = "vjoy";
static char backend_upper[16] = "VJOY"; /* wire/display form, mirrors Bun toUpperCase() */
static int is_tty = 0;
static int headless = 1; /* default: no console output/status line; pass --console for the live TTY view */

/* vJoy */
typedef BOOL (WINAPI *PFN_AcquireVJD)(UINT);
typedef VOID (WINAPI *PFN_RelinquishVJD)(UINT);
typedef int  (WINAPI *PFN_GetVJDStatus)(UINT);
typedef BOOL (WINAPI *PFN_SetAxis)(LONG, UINT, UINT);
typedef BOOL (WINAPI *PFN_SetBtn)(BOOL, UINT, UCHAR);
static HMODULE h_vjoy = NULL;
static PFN_AcquireVJD pAcquire = NULL;
static PFN_RelinquishVJD pRelinquish = NULL;
static PFN_GetVJDStatus pStatus = NULL;
static PFN_SetAxis pSetAxis = NULL;
static PFN_SetBtn pSetBtn = NULL;
static int vjoy_btn_cache[B_COUNT];
static int vjoy_ready = 0;

/* keyboard backend state */
static int kb_held[32];
enum { KB_L, KB_R, KB_THR, KB_BRK, KB_IL, KB_IR, KB_HORN, KB_LIGHTS, KB_DIP,
       KB_CAM1, KB_CAM2, KB_CAM3, KB_HB, KB_F5, KB_N };
static const unsigned short KB_SCAN[KB_N] = {
    0x1E /*A*/, 0x20 /*D*/, 0x11 /*W*/, 0x1F /*S*/, 0x2C /*Z*/, 0x2D /*X*/,
    0x23 /*H*/, 0x26 /*L*/, 0x1B /*]*/,
    0x02 /*1*/, 0x03 /*2*/, 0x04 /*3*/, 0x39 /*SPACE*/, 0x3F /*F5*/ };

/* TCP clients (guarded by g_lock) */
#define MAX_CLIENTS 16
static SOCKET tcp_clients[MAX_CLIENTS];
static int tcp_client_count = 0;

/* ---------------- console live line ---------------- */
static void console_event(const char *msg) {
    if (headless) return;
    if (is_tty) { printf("\r\x1b[K%s\n", msg); fflush(stdout); }
    else { puts(msg); fflush(stdout); }
}

static void draw_bar(char *out, size_t cap, double v, int w, int is_steer, double norm) {
    size_t n = 0;
    if (is_steer) {
        for (int i = 0; i < w; i++) {
            const char *g = "\xE2\x94\x80"; /* ─ */
            if (i == w / 2) g = "\xE2\x94\xBC"; /* ┼ */
            int vp = (int)lrint(((norm < -1 ? -1 : norm > 1 ? 1 : norm) + 1.0) / 2.0 * (w - 1));
            if (i == vp) g = "\xE2\x97\x8F"; /* ● */
            n += (size_t)snprintf(out + n, cap - n, "%s", g);
        }
        (void)v;
    } else {
        double f = v < 0 ? 0 : v > 1 ? 1 : v;
        int filled = (int)lrint(f * w);
        for (int i = 0; i < w; i++) n += (size_t)snprintf(out + n, cap - n, "%s", i < filled ? "\xE2\x96\x88" : "\xE2\x96\x91");
    }
}

/* snapshot values copied under lock for drawing */
typedef struct {
    double steer_norm, thr, brk, raw_deg;
    int btn[B_COUNT], connected, rtt;
} Snap;

static void snapshot_locked(Snap *s) {
    ULONGLONG now = GetTickCount64();
    int conn = (last_seen != 0 && now - last_seen < 2000) ? 1 : 0;
    double deg = conn ? raw_steer - center_offset : 0;
    double ad = fabs(deg);
    double t = 0;
    if (raw_touch) t = (conn ? raw_steer : 0) * CFG_SENS / CFG_MAXDEG; /* touch: no deadzone/offset */
    else if (ad >= CFG_DEADZONE) t = (deg - (deg > 0 ? CFG_DEADZONE : -CFG_DEADZONE)) * CFG_SENS / CFG_MAXDEG;
    if (t > 1) t = 1;
    if (t < -1) t = -1;
    s->steer_norm = t;
    s->thr = conn ? raw_thr : 0; s->brk = conn ? raw_brk : 0;
    s->raw_deg = raw_steer; s->connected = conn; s->rtt = conn ? raw_rtt : 0;
    memcpy(s->btn, raw_btn, sizeof(raw_btn));
}

static void draw_status_line(void) {
    if (!is_tty) return;
    Snap s; EnterCriticalSection(&g_lock); snapshot_locked(&s); unsigned long long pk = pkt_count; LeaveCriticalSection(&g_lock);
    char sb[256] = "", tb[128] = "", bb[128] = "", btns[256] = "";
    draw_bar(sb, sizeof(sb), 0, 21, 1, s.steer_norm);
    draw_bar(tb, sizeof(tb), s.thr, 10, 0, 0);
    draw_bar(bb, sizeof(bb), s.brk, 10, 0, 0);
    size_t bn = 0;
    for (int i = 0; i < B_COUNT; i++) if (s.btn[i]) bn += (size_t)snprintf(btns + bn, sizeof(btns) - bn, "%s%s", bn ? " " : "", BTN_NAMES[i]);
    if (!bn) snprintf(btns, sizeof(btns), "-");
    printf("\r\x1b[K\x1b[36m[BRIDGE]\x1b[0m %s %s STEER %s %+.1f\xC2\xB0  THR \x1b[32m%s\x1b[0m %3.0f%%  BRK \x1b[31m%s\x1b[0m %3.0f%%  [%s] SPD %ldkm/h RTT %dms pkt=%llu",
           s.connected ? "\x1b[32mLINK\xE2\x97\x8F\x1b[0m" : "\x1b[31mLINK\xE2\x97\x8B\x1b[0m",
           backend_upper, sb, s.raw_deg, tb, s.thr * 100.0, bb, s.brk * 100.0, btns, g_speed_kmh, s.rtt, pk);
    fflush(stdout);
}

/* ---------------- output backends (called with g_lock held) ---------------- */
static int axis_val(double v) {
    if (v < 0) v = 0;
    if (v > 1) v = 1;
    long r = lrint(1.0 + v * 32767.0);
    if (r < 1) r = 1;
    if (r > 32768) r = 32768;
    return (int)r;
}

static void kb_emit(int idx, int down) {
    if (kb_held[idx] == down) return;
    kb_held[idx] = down;
    INPUT in;
    memset(&in, 0, sizeof(in));
    in.type = INPUT_KEYBOARD;
    in.ki.wScan = KB_SCAN[idx];
    in.ki.dwFlags = KEYEVENTF_SCANCODE | (down ? 0 : KEYEVENTF_KEYUP);
    SendInput(1, &in, (int)sizeof(INPUT));
}

static void apply_locked(ULONGLONG now) {
    Snap s; snapshot_locked(&s);
    /* smoothing advances per apply call (packet-rate when fresh, timer-rate when stale); decay when stale (mirrors Bun canonical()) */
    smoothed += SMOOTH_ALPHA * (s.steer_norm - smoothed);
    if (!s.connected) smoothed *= 0.8;
    if (fabs(smoothed) < 0.001) smoothed = 0;
    double norm = smoothed;

    if (backend == 2) return; /* dry: console line is the output */

    if (backend == 0 && vjoy_ready) {
        pSetAxis(axis_val((norm + 1) / 2.0), 1, 48);            /* X  steer */
        pSetAxis(axis_val(s.thr), 1, 50);                        /* Z  throttle */
        pSetAxis(axis_val(s.brk), 1, 53);                        /* Rz brake */
        for (int i = 0; i < B_COUNT; i++) {
            int v = s.btn[i] ? 1 : 0;
            if (vjoy_btn_cache[i] != v) { vjoy_btn_cache[i] = v; pSetBtn(v ? TRUE : FALSE, 1, (UCHAR)BTN_VJOY[i]); }
        }
        return;
    }
    /* keyboard (SendInput) */
    {
        ULONGLONG ph = now % 100;
        int pwm_thr = s.thr <= 0.02 ? 0 : s.thr >= 0.98 ? 1 : (ph < (ULONGLONG)(s.thr * 100));
        int pwm_brk = s.brk <= 0.02 ? 0 : s.brk >= 0.98 ? 1 : (ph < (ULONGLONG)(s.brk * 100));
        kb_emit(KB_L, norm < -0.06);
        kb_emit(KB_R, norm > 0.06);
        kb_emit(KB_THR, pwm_thr);
        kb_emit(KB_BRK, pwm_brk);
        kb_emit(KB_IL, s.btn[B_IL] || s.btn[B_HZ]);
        kb_emit(KB_IR, s.btn[B_IR] || s.btn[B_HZ]);
        kb_emit(KB_HORN, s.btn[B_HORN]);
        kb_emit(KB_LIGHTS, s.btn[B_LIGHTS]);
        kb_emit(KB_DIP, s.btn[B_DIP]);
        kb_emit(KB_HB, s.btn[B_HB]);
        kb_emit(KB_F5, s.btn[B_F5]);
        kb_emit(KB_CAM1, s.btn[B_CAM1]);
        kb_emit(KB_CAM2, s.btn[B_CAM2]);
        kb_emit(KB_CAM3, s.btn[B_CAM3]);
    }
}

static void release_all_locked(void) {
    if (backend == 0 && vjoy_ready) {
        pSetAxis(16384, 1, 48); pSetAxis(1, 1, 50); pSetAxis(1, 1, 53);
        for (int i = 0; i < B_COUNT; i++) if (vjoy_btn_cache[i] != 0) { vjoy_btn_cache[i] = 0; pSetBtn(FALSE, 1, (UCHAR)BTN_VJOY[i]); }
    } else if (backend == 1) {
        for (int i = 0; i < KB_N; i++) kb_emit(i, 0);
    }
}

/* ---------------- JSON ingest ---------------- */
static int json_num(const char *s, const char *key, double *out) {
    char pat[64]; snprintf(pat, sizeof(pat), "\"%s\":", key);
    const char *p = strstr(s, pat);
    if (!p) return 0;
    char *end = NULL;
    double v = strtod(p + strlen(pat), &end);
    if (end == p + strlen(pat)) return 0;
    *out = v; return 1;
}

/* returns 1 if the packet was accepted/counted (pkt_count++), 0 if dropped
   (flush control, stale ts, or unparsable) — callers PONG only accepted packets */
static int ingest_line(const char *line) {
    ULONGLONG now = GetTickCount64();
    EnterCriticalSection(&g_lock);
    if (strstr(line, "\"flush\"")) {
        double fv; if (json_num(line, "ts", &fv)) last_ts = (long long)fv;
        memset(raw_btn, 0, sizeof(raw_btn));
        raw_touch = 0;
        raw_steer = raw_thr = raw_brk = 0; last_seen = 0; raw_ts = -1; raw_rtt = 0; smoothed = 0;
        apply_locked(now);
        LeaveCriticalSection(&g_lock);
        return 0;
    }
    double steer = 0, thr = 0, brk = 0, tsv = 0, rttv = 0;
    int have_ts = json_num(line, "ts", &tsv);
    if (line[0] == 'S' && line[1] == 'T') { /* legacy STEER:deg:hb */
        int hb = 0;
        if (sscanf(line, "STEER:%lf:%d", &steer, &hb) < 1) { LeaveCriticalSection(&g_lock); return 0; }
        raw_touch = 0;
        (void)hb;
        raw_steer = steer; raw_thr = 0; raw_brk = 0; memset(raw_btn, 0, sizeof(raw_btn));
    } else {
        if (!json_num(line, "steer", &steer)) { LeaveCriticalSection(&g_lock); return 0; }
        json_num(line, "thr", &thr); json_num(line, "brk", &brk);
        if (have_ts) {
            long long ts = (long long)tsv;
            if (ts < last_ts) { LeaveCriticalSection(&g_lock); return 0; } /* stale queued packet */
            last_ts = ts; raw_ts = ts;
        }
        if (json_num(line, "rtt", &rttv)) raw_rtt = (int)rttv;
        raw_touch = strstr(line, "\"touch\"") ? 1 : 0;
        raw_steer = steer;
        raw_thr = thr < 0 ? 0 : thr > 1 ? 1 : thr;
        raw_brk = brk < 0 ? 0 : brk > 1 ? 1 : brk;
        for (int i = 0; i < B_COUNT; i++) {
            char pat[32]; snprintf(pat, sizeof(pat), "\"%s\":", BTN_NAMES[i]);
            const char *p = strstr(line, pat);
            raw_btn[i] = 0;
            if (p) { const char *q = p + strlen(pat); while (*q == ' ' || *q == '\t') q++; raw_btn[i] = (*q == '1' || *q == 't') ? 1 : 0; }
        }
    }
    last_seen = now; pkt_count++;
    if (center_requested) { center_offset = raw_steer; smoothed = 0; center_requested = 0; }
    apply_locked(now);
    LeaveCriticalSection(&g_lock);
    return 1;
}

/* ---------------- threads ---------------- */
static void note_phone_ip(const char *addr) {
    if (!strcmp(addr, "127.0.0.1")) return;
    EnterCriticalSection(&g_lock);
    int changed = strcmp(phone_ip, addr) != 0;
    if (changed) snprintf(phone_ip, sizeof(phone_ip), "%s", addr);
    LeaveCriticalSection(&g_lock);
    if (changed) { char m[128]; snprintf(m, sizeof(m), "[udp] phone detected at %s", addr); console_event(m); }
}

static void set_transport(const char *t) {
    EnterCriticalSection(&g_lock);
    snprintf(last_transport, sizeof(last_transport), "%s", t);
    LeaveCriticalSection(&g_lock);
}

static DWORD WINAPI udp_thread(LPVOID arg) {
    (void)arg;
    SOCKET s = socket(AF_INET, SOCK_DGRAM, IPPROTO_UDP);
    BOOL yes = TRUE; setsockopt(s, SOL_SOCKET, SO_REUSEADDR, (const char *)&yes, sizeof(yes));
    struct sockaddr_in a = {0}; a.sin_family = AF_INET; a.sin_addr.s_addr = INADDR_ANY; a.sin_port = htons(PORT);
    if (bind(s, (struct sockaddr *)&a, sizeof(a))) { console_event("[udp] bind failed"); fatal_error = 1; return 1; }
    console_event("[udp] listening 0.0.0.0:42424 (LAN auto-discovery or manual PC IP)");
    char buf[4096];
    ULONGLONG last_hello = 0;
    while (1) {
        struct sockaddr_in from; int flen = sizeof(from);
        int n = recvfrom(s, buf, sizeof(buf) - 1, 0, (struct sockaddr *)&from, &flen);
        if (n <= 0) continue;
        buf[n] = 0;
        char addr[64]; inet_ntop(AF_INET, &from.sin_addr, addr, sizeof(addr));
        set_transport("udp/wifi");
        note_phone_ip(addr);
        int accepted = ingest_line(buf);
        ULONGLONG now = GetTickCount64();
        if (now - last_hello > 900) { last_hello = now; char h[64]; int hl = snprintf(h, sizeof(h), "HELLO %s %ld\n", backend_upper, g_speed_kmh); sendto(s, h, hl, 0, (struct sockaddr *)&from, flen); }
        if (accepted) {
            EnterCriticalSection(&g_lock);
            long long ts = raw_ts; unsigned long long pk = pkt_count;
            LeaveCriticalSection(&g_lock);
            if (pk % 3 == 0 && ts >= 0) { char m[64]; int ml = snprintf(m, sizeof(m), "PONG %lld\n", ts); sendto(s, m, ml, 0, (struct sockaddr *)&from, flen); }
        }
    }
}

static DWORD WINAPI beacon_thread(LPVOID arg) {
    (void)arg;
    SOCKET s = socket(AF_INET, SOCK_DGRAM, IPPROTO_UDP);
    BOOL yes = TRUE; setsockopt(s, SOL_SOCKET, SO_REUSEADDR, (const char *)&yes, sizeof(yes));
    BOOL bc = TRUE; setsockopt(s, SOL_SOCKET, SO_BROADCAST, (const char *)&bc, sizeof(bc));
    struct sockaddr_in a = {0}; a.sin_family = AF_INET; a.sin_addr.s_addr = INADDR_ANY; a.sin_port = htons(BEACON_PORT);
    if (bind(s, (struct sockaddr *)&a, sizeof(a))) { console_event("[beacon] bind failed"); fatal_error = 1; return 1; }
    console_event("[beacon] broadcasting on udp/42425 (phone auto-detects this PC)");
    char buf[256];
    ULONGLONG last_send = 0;
    while (1) {
        fd_set rf; FD_ZERO(&rf); FD_SET(s, &rf);
        struct timeval tv; tv.tv_sec = 0; tv.tv_usec = 200000;
        int r = select(0, &rf, NULL, NULL, &tv);
        ULONGLONG now = GetTickCount64();
        if (now - last_send >= 1000) {
            last_send = now;
            struct sockaddr_in dst = {0}; dst.sin_family = AF_INET; dst.sin_addr.s_addr = INADDR_BROADCAST; dst.sin_port = htons(BEACON_PORT);
            char m[128]; int ml = snprintf(m, sizeof(m), "GYROWHEEL_BRIDGE %d %s", PORT, backend_upper);
            sendto(s, m, ml, 0, (struct sockaddr *)&dst, sizeof(dst));
        }
        if (r > 0) {
            struct sockaddr_in from; int flen = sizeof(from);
            int n = recvfrom(s, buf, sizeof(buf) - 1, 0, (struct sockaddr *)&from, &flen);
            if (n > 0) {
                buf[n] = 0;
                if (!strncmp(buf, "DISCOVER", 8)) {
                    char m[128]; int ml = snprintf(m, sizeof(m), "GYROWHEEL_BRIDGE %d %s", PORT, backend_upper);
                    sendto(s, m, ml, 0, (struct sockaddr *)&from, flen);
                }
            }
        }
    }
}

static DWORD WINAPI tcp_client_thread(LPVOID arg) {
    SOCKET c = (SOCKET)(uintptr_t)arg;
    char hello[64]; int hl = snprintf(hello, sizeof(hello), "HELLO %s %ld\n", backend_upper, g_speed_kmh);
    send(c, hello, hl, 0);
    char *acc = (char *)calloc(1, 16384); size_t acc_len = 0;
    char buf[4096];
    while (1) {
        int n = recv(c, buf, sizeof(buf), 0);
        if (n <= 0) break;
        if (acc_len + (size_t)n >= 16383) acc_len = 0;
        memcpy(acc + acc_len, buf, n); acc_len += n; acc[acc_len] = 0;
        char *nl;
        while ((nl = strchr(acc, '\n')) != NULL) {
            *nl = 0;
            set_transport("tcp/adb");
            int accepted = ingest_line(acc);
            if (accepted) {
                EnterCriticalSection(&g_lock); long long ts = raw_ts; unsigned long long pk = pkt_count; LeaveCriticalSection(&g_lock);
                if (pk % 3 == 0 && ts >= 0) { char m[64]; int ml = snprintf(m, sizeof(m), "PONG %lld\n", ts); send(c, m, ml, 0); }
            }
            size_t rest = acc_len - (size_t)(nl - acc) - 1;
            memmove(acc, nl + 1, rest); acc_len = rest; acc[acc_len] = 0;
        }
    }
    EnterCriticalSection(&g_lock);
    for (int i = 0; i < tcp_client_count; i++) if (tcp_clients[i] == c) { tcp_clients[i] = tcp_clients[--tcp_client_count]; break; }
    LeaveCriticalSection(&g_lock);
    closesocket(c); free(acc);
    console_event("[tcp] phone disconnected");
    return 0;
}

static DWORD WINAPI tcp_accept_thread(LPVOID arg) {
    (void)arg;
    SOCKET ls = socket(AF_INET, SOCK_STREAM, IPPROTO_TCP);
    BOOL yes = TRUE; setsockopt(ls, SOL_SOCKET, SO_REUSEADDR, (const char *)&yes, sizeof(yes));
    struct sockaddr_in a = {0}; a.sin_family = AF_INET; a.sin_addr.s_addr = htonl(INADDR_LOOPBACK); a.sin_port = htons(PORT);
    if (bind(ls, (struct sockaddr *)&a, sizeof(a)) || listen(ls, 4)) { console_event("[tcp] bind/listen failed"); fatal_error = 1; return 1; }
    console_event("[tcp] listening 127.0.0.1:42424 (adb reverse)");
    while (1) {
        struct sockaddr_in from; int flen = sizeof(from);
        SOCKET c = accept(ls, (struct sockaddr *)&from, &flen);
        if (c == INVALID_SOCKET) continue;
        char addr[64]; inet_ntop(AF_INET, &from.sin_addr, addr, sizeof(addr));
        char m[128]; snprintf(m, sizeof(m), "[tcp] phone connected %s:%d", addr, ntohs(from.sin_port)); console_event(m);
        EnterCriticalSection(&g_lock);
        if (tcp_client_count < MAX_CLIENTS) tcp_clients[tcp_client_count++] = c;
        LeaveCriticalSection(&g_lock);
        HANDLE ht = CreateThread(NULL, 0, tcp_client_thread, (LPVOID)(uintptr_t)c, 0, NULL);
        if (ht) CloseHandle(ht);
    }
}

static DWORD WINAPI hb_thread(LPVOID arg) {
    (void)arg;
    while (1) {
        Sleep(500);
        char m[64]; int ml = snprintf(m, sizeof(m), "HB %s %ld\n", backend_upper, g_speed_kmh);
        SOCKET snapshot[MAX_CLIENTS]; int nclients;
        EnterCriticalSection(&g_lock);
        nclients = tcp_client_count;
        memcpy(snapshot, tcp_clients, sizeof(SOCKET) * (size_t)nclients);
        LeaveCriticalSection(&g_lock);
        for (int i = 0; i < nclients; i++) send(snapshot[i], m, ml, 0);
    }
    return 0;
}

/* ETS2 telemetry (nlhans plugin): shared memory "Local\SimTelemetryETS2", speed float @24, plugin rev @8 == 5 */
static DWORD WINAPI telemetry_thread(LPVOID arg) {
    (void)arg;
    HANDLE hmap = NULL; const char *view = NULL;
    while (1) {
        if (!view) {
            hmap = OpenFileMappingA(FILE_MAP_READ, FALSE, "Local\\SimTelemetryETS2");
            if (hmap) {
                view = (const char *)MapViewOfFile(hmap, FILE_MAP_READ, 0, 0, 16384);
                if (view) console_event("[telemetry] ETS2 shared memory attached");
            }
            if (!view) { g_speed_kmh = 0; Sleep(1000); continue; }
        }
        unsigned int rev = *(const unsigned int *)(view + 8);
        if (rev == 5) {
            float spd = *(const float *)(view + 24); /* m/s */
            g_speed_kmh = (spd >= -2.0f && spd < 150.0f) ? lrint(fabsf(spd) * 3.6f) : 0;
        } else g_speed_kmh = 0;
        Sleep(100);
    }
    return 0;
}

static DWORD WINAPI timer_thread(LPVOID arg) {
    (void)arg;
    while (1) {
        Sleep(100);
        ULONGLONG now = GetTickCount64();
        EnterCriticalSection(&g_lock);
        if (center_requested) { center_offset = raw_steer; smoothed = 0; center_requested = 0; }
        apply_locked(now);
        LeaveCriticalSection(&g_lock);
        draw_status_line();
    }
    return 0;
}

static DWORD WINAPI stdin_thread(LPVOID arg) {
    (void)arg;
    char line[256];
    while (fgets(line, sizeof(line), stdin)) {
        EnterCriticalSection(&g_lock); center_requested = 1; LeaveCriticalSection(&g_lock);
        console_event("[bridge] centered");
    }
    return 0;
}

static volatile int shutting_down = 0;
static BOOL WINAPI ctrl_handler(DWORD type) {
    (void)type;
    shutting_down = 1;
    EnterCriticalSection(&g_lock);
    memset(raw_btn, 0, sizeof(raw_btn)); raw_steer = raw_thr = raw_brk = 0; last_seen = 0;
    apply_locked(GetTickCount64());
    release_all_locked();
    LeaveCriticalSection(&g_lock);
    if (vjoy_ready && pRelinquish) pRelinquish(1);
    if (headless) { /* silent */ }
    else if (is_tty) printf("\r\x1b[K[bridge] shutting down, releasing controls\n");
    else puts("[bridge] shutting down, releasing controls");
    fflush(stdout);
    _exit(0);
    return TRUE;
}

static int vjoy_init(void) {
    const char *paths[] = {"C:\\Program Files\\vJoy\\x64\\vJoyInterface.dll", "vJoyInterface.dll"};
    for (int i = 0; i < 2 && !h_vjoy; i++) h_vjoy = LoadLibraryA(paths[i]);
    if (!h_vjoy) { printf("[bridge] vJoyInterface.dll not found\n"); return 0; }
    /* GetProcAddress returns FARPROC; casting to the real prototype is the standard Win32 FFI idiom. */
#pragma GCC diagnostic push
#pragma GCC diagnostic ignored "-Wcast-function-type"
    pAcquire = (PFN_AcquireVJD)GetProcAddress(h_vjoy, "AcquireVJD");
    pRelinquish = (PFN_RelinquishVJD)GetProcAddress(h_vjoy, "RelinquishVJD");
    pStatus = (PFN_GetVJDStatus)GetProcAddress(h_vjoy, "GetVJDStatus");
    pSetAxis = (PFN_SetAxis)GetProcAddress(h_vjoy, "SetAxis");
    pSetBtn = (PFN_SetBtn)GetProcAddress(h_vjoy, "SetBtn");
#pragma GCC diagnostic pop
    if (!pAcquire || !pSetAxis || !pSetBtn) { printf("[bridge] vJoy exports missing\n"); return 0; }
    int st = pStatus ? pStatus(1) : 1; /* OWN=0 FREE=1 BUSY=2 MISS=3 UNKN=4 */
    if (st == 3 || st == 4) { printf("[bridge] vJoy device 1 missing (status=%d); enable it in vJoyConf\n", st); return 0; }
    if (st == 2) { printf("[bridge] vJoy device 1 busy (status=2)\n"); return 0; }
    if (!pAcquire(1)) { printf("[bridge] AcquireVJD(1) failed\n"); return 0; }
    for (int i = 0; i < B_COUNT; i++) vjoy_btn_cache[i] = -1;
    vjoy_ready = 1;
    return 1;
}

int main(int argc, char **argv) {
    const char *mode = "auto";
    for (int i = 1; i < argc; i++) {
        if (!strcmp(argv[i], "--mode") && i + 1 < argc) mode = argv[++i];
        else if (!strncmp(argv[i], "--mode=", 7)) mode = argv[i] + 7;
        else if (!strcmp(argv[i], "--console")) headless = 0;
        else if (!strcmp(argv[i], "--headless")) headless = 1;
    }
    HANDLE hout = GetStdHandle(STD_OUTPUT_HANDLE);
    is_tty = (GetFileType(hout) == FILE_TYPE_CHAR && GetConsoleWindow() != NULL);
    if (headless) is_tty = 0; /* silences console_event + live status line */
    if (is_tty) { DWORD m = 0; if (GetConsoleMode(hout, &m)) SetConsoleMode(hout, m | 0x0004); /* ENABLE_VIRTUAL_TERMINAL_PROCESSING */
                  SetConsoleOutputCP(65001); /* CP_UTF8 so the UTF-8 box/bar glyphs render instead of mojibake */ }

    WSADATA wsa;
    if (WSAStartup(MAKEWORD(2, 2), &wsa)) { fprintf(stderr, "[bridge] WSAStartup failed\n"); return 1; }
    InitializeCriticalSection(&g_lock);
    SetConsoleCtrlHandler(ctrl_handler, TRUE);

    if (!strcmp(mode, "dry")) { backend = 2; backend_name = "dry"; }
    else if (!strcmp(mode, "keyboard")) { backend = 1; backend_name = "keyboard"; }
    else if (!strcmp(mode, "vjoy")) {
        if (!vjoy_init()) { fprintf(stderr, "[bridge] vJoy unavailable, exiting (use --mode keyboard for fallback)\n"); return 1; }
        backend = 0; backend_name = "vjoy";
    } else { /* auto */
        if (vjoy_init()) { backend = 0; backend_name = "vjoy"; }
        else { if (!headless) printf("[bridge] vJoy unavailable -> keyboard fallback\n"); backend = 1; backend_name = "keyboard"; }
    }
    memset(backend_upper, 0, sizeof(backend_upper));
    size_t bi = 0;
    for (; backend_name[bi] && bi + 1 < sizeof(backend_upper); bi++)
        backend_upper[bi] = (char)toupper((unsigned char)backend_name[bi]);
    backend_upper[bi] = '\0';
    if (!headless) {
        printf("[bridge] output=%s gamePort=%d\n", backend_name, PORT);
        printf("[bridge] hold phone like a wheel, tap CENTER on phone. Ctrl+C to quit.\n");
        fflush(stdout);
    }

    HANDLE threads[6];
    threads[0] = CreateThread(NULL, 0, udp_thread, NULL, 0, NULL);
    threads[1] = CreateThread(NULL, 0, beacon_thread, NULL, 0, NULL);
    threads[2] = CreateThread(NULL, 0, tcp_accept_thread, NULL, 0, NULL);
    threads[3] = CreateThread(NULL, 0, hb_thread, NULL, 0, NULL);
    threads[4] = CreateThread(NULL, 0, timer_thread, NULL, 0, NULL);
    threads[5] = CreateThread(NULL, 0, telemetry_thread, NULL, 0, NULL);
    if (!headless) CreateThread(NULL, 0, stdin_thread, NULL, 0, NULL); /* Enter-to-center needs a console */
    for (int i = 0; i < 6; i++) if (threads[i]) CloseHandle(threads[i]);
    /* bind failures set fatal_error from their listener thread; exit non-zero
       instead of idling forever with a dead listener */
    while (!shutting_down && !fatal_error) Sleep(1000);
    return fatal_error ? 1 : 0;
}
