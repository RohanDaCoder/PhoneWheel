/*
 * ETS2 Touch Wheel bridge — touch-only, WiFi-LAN UDP, vJoy-only.
 * phone --UDP 42424 (binary "GW3T")--> this --> vJoy device 1 | beacon 42425
 * Build: .\build_bridge.ps1  (embeds the official vJoy installer for first-run driver setup)
 *   or: gcc -O2 -std=c11 -Wall -Wextra -o bridge-c/phonewheel-bridge.exe bridge-c/main.c -lws2_32 -lm -lsetupapi -lhid -ladvapi32 -lshell32
 * Usage: bridge-c/phonewheel-bridge.exe [--console]
 *        first run on a PC without vJoy installs the signed driver (UAC prompt), then runs.
 */
#define WIN32_LEAN_AND_MEAN
#ifndef _WIN32_WINNT
#define _WIN32_WINNT 0x0600
#endif
#include <winsock2.h>
#include <ws2tcpip.h>
#include <windows.h>
#include <mswsock.h>
#include <stdio.h>
#include <stdlib.h>
#include <stdarg.h>
#include <stdint.h>
#include <string.h>
#include <math.h>
#include <setupapi.h>
#include <hidsdi.h>
#include <shellapi.h>
#include <winioctl.h>
#include <wchar.h>
#include "vjoy-descriptor.h" /* canonical Device 1 HID descriptor (vJoy, MIT) */

#ifndef ENABLE_VIRTUAL_TERMINAL_PROCESSING
#define ENABLE_VIRTUAL_TERMINAL_PROCESSING 0x0004
#endif

enum { PORT = 42424, BEACON_PORT = 42425, DEV = 1, TIMEOUT_MS = 300, PKT_LEN = 36 };
#define PROTO_VER 3
#define BRIDGE_VER "1.0"
enum { B_IL, B_IR, B_HZ, B_HORN, B_LIGHTS, B_DIP, B_CAM1, B_CAM2, B_CAM3, B_HB, B_F5, B_COUNT };
static const char *BTN_NAME[B_COUNT] = {"il","ir","hz","horn","lights","dip","cam1","cam2","cam3","hb","f5"};
static const UCHAR BTN_ID[B_COUNT] = {2, 3, 9, 4, 5, 6, 1, 7, 8, 10, 11};

/* wire (little-endian): "GW3T" u32 seq | i64 ts_ms | f32 steer[-1,1] thr[0,1] brk[0,1] | u32 btn | u16 rtt | u8 flags | u8 proto */
#pragma pack(push, 1)
typedef struct { char magic[4]; uint32_t seq; int64_t ts; float steer, thr, brk; uint32_t btn; uint16_t rtt; uint8_t flags, proto; } Bin;
#pragma pack(pop)
_Static_assert(sizeof(Bin) == PKT_LEN, "wire layout");

/* ---- vJoy driver client (no DLL) ----
 * Reimplemented from BrunnerInnovation/vJoy inc/public.h (MIT License,
 * Copyright (c) 2017 Shaul Eizikovich - see vJoy-LICENSE.txt):
 * one control interface per device (GUID_DEVINTERFACE_VJOY, path suffix
 * "device_NNN"); positions are pushed as one JOYSTICK_POSITION_V3 struct
 * via LOAD_POSITIONS. Axis map: X->wAxisX, Z->wAxisZ, Rz->wAxisZRot. */
static const GUID GUID_VJOY_IFACE = {0x781EF630,0x72B2,0x11d2,{0xB8,0x52,0x00,0xC0,0x4F,0xAD,0x51,0x01}};
static const GUID GUID_HID_IFACE  = {0x4D1E55B2,0xF16F,0x11CF,{0x88,0xCB,0x00,0x11,0x11,0x00,0x00,0x30}};
#define IOCTL_LOAD_POSITIONS CTL_CODE(FILE_DEVICE_UNKNOWN, 0x910, METHOD_BUFFERED, FILE_WRITE_ACCESS)
#define IOCTL_GET_DEV_STAT   CTL_CODE(FILE_DEVICE_UNKNOWN, 0x91D, METHOD_BUFFERED, FILE_ANY_ACCESS)
#define IOCTL_RESET_DEV      CTL_CODE(FILE_DEVICE_UNKNOWN, 0x91F, METHOD_BUFFERED, FILE_ANY_ACCESS)
#define VJOY_SETUP_RESOURCE 101

typedef struct {
    BYTE bDevice;
    LONG wThrottle, wRudder, wAileron;
    LONG wAxisX, wAxisY, wAxisZ;
    LONG wAxisXRot, wAxisYRot, wAxisZRot;
    LONG wSlider, wDial;
    LONG wWheel, wAccelerator, wBrake, wClutch, wSteering;
    LONG wAxisVX, wAxisVY;
    LONG lButtons;
    DWORD bHats, bHatsEx1, bHatsEx2, bHatsEx3;
    LONG lButtonsEx1, lButtonsEx2, lButtonsEx3;
    LONG wAxisVZ, wAxisVBRX, wAxisVBRY, wAxisVBRZ;
} JoyPosV3;
_Static_assert(sizeof(JoyPosV3) == 124, "JOYSTICK_POSITION_V3 layout");

enum { VJ_OK, VJ_BUSY, VJ_NO_DRIVER, VJ_NO_DEVICE };
static HANDLE vj_dev = INVALID_HANDLE_VALUE;
static JoyPosV3 vj_pos;

static void vj_push(void) {
    DWORD ob = 0;
    if (vj_dev != INVALID_HANDLE_VALUE)
        DeviceIoControl(vj_dev, IOCTL_LOAD_POSITIONS, &vj_pos, sizeof(vj_pos), NULL, 0, &ob, NULL);
}

static CRITICAL_SECTION lock;
static struct { double steer, thr, brk; unsigned btn; int rtt; long long ts, last_ts;
                ULONGLONG seen; unsigned long long pkts; char ip[46]; } in = { .ts = -1, .last_ts = -1, .ip = "-" };
static unsigned btn_sent;
static int ax_sent[3] = {-1, -1, -1};
static volatile LONG speed_kmh, fatal;
/* ETS2 telemetry (SimTelemetryETS2 rev5 subset; offsets from nlhans/ets2-sdk-plugin common header).
 * Flags: 1 parkBrake, 2 blinkerLeftOn, 4 blinkerRightOn, 8 lightsParking, 16 lightsBeamLow,
 *        32 lightsBeamHigh, 64 wipers, 128 engineEnabled. (Mirror of Protocol TF_* on the phone.) */
static volatile LONG tel_available, tel_flags;
static volatile float tel_fuel, tel_fuelcap, tel_fuelcons, tel_route_m;
static int console, tty;

static double clampd(double v, double lo, double hi) { return v < lo ? lo : v > hi ? hi : v; }

static void logmsg(const char *fmt, ...) {
    if (!console) return;
    if (tty) fputs("\r\x1b[K", stdout);
    va_list ap; va_start(ap, fmt); vfprintf(stdout, fmt, ap); va_end(ap);
    putchar('\n'); fflush(stdout);
}

static int axis_val(double v) { return (int)lrint(1.0 + clampd(v, 0, 1) * 32767.0); }

static void apply_locked(void) {                    /* no smoothing: touch is already clean */
    int conn = in.seen && GetTickCount64() - in.seen < TIMEOUT_MS;
    int ax[3] = { axis_val(conn ? (in.steer + 1) * 0.5 : 0.5), axis_val(conn ? in.thr : 0), axis_val(conn ? in.brk : 0) };
    unsigned btn = conn ? in.btn : 0;
    int changed = btn != btn_sent || ax[0] != ax_sent[0] || ax[1] != ax_sent[1] || ax[2] != ax_sent[2];
    if (!changed) return;
    vj_pos.wAxisX = ax[0]; vj_pos.wAxisZ = ax[1]; vj_pos.wAxisZRot = ax[2];
    vj_pos.lButtons = 0;
    for (int i = 0; i < B_COUNT; i++) if ((btn >> i) & 1) vj_pos.lButtons |= (LONG)(1u << (BTN_ID[i] - 1));
    vj_push();
    ax_sent[0] = ax[0]; ax_sent[1] = ax[1]; ax_sent[2] = ax[2];
    btn_sent = btn;
}

static void release_locked(void) {
    vj_pos.wAxisX = 16384; vj_pos.wAxisZ = 1; vj_pos.wAxisZRot = 1; vj_pos.lButtons = 0;
    vj_push();
    ax_sent[0] = 16384; ax_sent[1] = 1; ax_sent[2] = 1;
    btn_sent = 0;
}

typedef struct { int ok; long long ts; unsigned long long n; } Ack;

static Ack ingest(const char *s, int n) {
    Ack a = {0, -1, 0};
    if (n != PKT_LEN) return a;
    Bin b; memcpy(&b, s, sizeof b);
    if (memcmp(b.magic, "GW3T", 4) || b.proto != PROTO_VER) {
        static char rej_ip[46] = ""; static int rej_proto = -99;
        if (strcmp(rej_ip, in.ip) || rej_proto != b.proto) {
            snprintf(rej_ip, sizeof rej_ip, "%s", in.ip); rej_proto = b.proto;
            logmsg("[udp] rejected incompatible client (proto=%d from %s, need %d)", b.proto, in.ip, PROTO_VER);
        }
        return a;
    }
    EnterCriticalSection(&lock);
    if (b.flags & 1) {                              /* flush: immediate release */
        in.steer = in.thr = in.brk = 0; in.btn = 0; in.rtt = 0; in.seen = 0; in.ts = -1;
        in.last_ts = b.ts;
        apply_locked();
    } else if (b.ts >= in.last_ts) {                /* drop stale/reordered */
        in.last_ts = in.ts = b.ts;
        in.steer = clampd(b.steer, -1, 1);
        in.thr = clampd(b.thr, 0, 1);
        in.brk = clampd(b.brk, 0, 1);
        in.btn = b.btn & ((1u << B_COUNT) - 1);
        in.rtt = b.rtt;
        in.seen = GetTickCount64();
        in.pkts++;
        apply_locked();
        a = (Ack){1, in.ts, in.pkts};
    }
    LeaveCriticalSection(&lock);
    return a;
}

static int pong(Ack a, char *m, size_t cap) {
    return (a.ok && a.n % 3 == 0 && a.ts >= 0) ? snprintf(m, cap, "PONG %lld\n", a.ts) : 0;
}

static DWORD WINAPI udp_thread(LPVOID unused) {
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
        if (WSAPoll(&pfd, 1, -1) <= 0) continue;
        int n = 0; struct sockaddr_in from; int fl = sizeof from;
        for (;;) {                                  /* drain to newest: latest state wins */
            struct sockaddr_in f2; int fl2 = sizeof f2;
            int k = recvfrom(s, buf, sizeof buf - 1, 0, (struct sockaddr *)&f2, &fl2);
            if (k <= 0) break;
            n = k; from = f2; fl = fl2;
        }
        if (n <= 0) continue;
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
            int l = snprintf(m, sizeof m, "HELLO VJOY %ld %d %s %ld %ld %.0f %.0f %.2f %.0f\n", speed_kmh, PROTO_VER, BRIDGE_VER, tel_available, tel_flags, (double)tel_fuel, (double)tel_fuelcap, (double)tel_fuelcons, (double)tel_route_m);
            sendto(s, m, l, 0, (struct sockaddr *)&from, fl);
        }
        int l = pong(a, m, sizeof m);
        if (l) sendto(s, m, l, 0, (struct sockaddr *)&from, fl);
    }
}

static DWORD WINAPI beacon_thread(LPVOID unused) {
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
        int l = snprintf(m, sizeof m, "PHONEWHEEL_BRIDGE %d VJOY %d %s", PORT, PROTO_VER, BRIDGE_VER);
        ULONGLONG now = GetTickCount64();
        if (now - last >= 1000) { last = now; sendto(s, m, l, 0, (struct sockaddr *)&bc, sizeof bc); }
        struct sockaddr_in from; int fl = sizeof from;
        int n = recvfrom(s, buf, sizeof buf - 1, 0, (struct sockaddr *)&from, &fl);
        if (n >= 8 && !memcmp(buf, "DISCOVER", 8)) sendto(s, m, l, 0, (struct sockaddr *)&from, fl);
    }
}

typedef struct { double steer, thr, brk; unsigned btn; int conn, rtt; unsigned long long pkts; } Snap;

static Snap snap_locked(void) {
    int conn = in.seen && GetTickCount64() - in.seen < TIMEOUT_MS;
    return (Snap){ conn ? in.steer : 0, conn ? in.thr : 0, conn ? in.brk : 0,
                   conn ? in.btn : 0, conn, conn ? in.rtt : 0, in.pkts };
}

static void bar(char *out, size_t cap, double v, int w, int steer) {
    int pos = (int)lrint(steer ? (clampd(v, -1, 1) + 1) * 0.5 * (w - 1) : clampd(v, 0, 1) * w);
    size_t n = 0;
    for (int i = 0; i < w && n + 4 < cap; i++) {
        const char *g = steer ? (i == pos ? "\xE2\x97\x8F" : i == w / 2 ? "\xE2\x94\xBC" : "\xE2\x94\x80")
                              : (i < pos ? "\xE2\x96\x88" : "\xE2\x96\x91");
        n += (size_t)snprintf(out + n, cap - n, "%s", g);
    }
}

static void draw_status(const Snap *s) {
    char sb[96], tb[48], bb[48], bs[128];
    size_t n = 0;
    for (int i = 0; i < B_COUNT; i++)
        if ((s->btn >> i) & 1) n += (size_t)snprintf(bs + n, sizeof bs - n, "%s%s", n ? " " : "", BTN_NAME[i]);
    if (!n) snprintf(bs, sizeof bs, "-");
    /* Fit the line to the terminal width so it never wraps (wrap + \r\x1b[K redraw = scroll spam).
     * Bar glyphs are 3-byte UTF-8 but 1 cell wide; budget counts cells. Shrink bars first,
     * then drop the button list, before accepting any overflow. */
    int budget = 120;
    CONSOLE_SCREEN_BUFFER_INFO csbi;
    if (GetConsoleScreenBufferInfo(GetStdHandle(STD_OUTPUT_HANDLE), &csbi) && csbi.dwSize.X > 0) budget = csbi.dwSize.X - 1;
    if (budget < 20) budget = 20;
    char n1[16], n2[16], n3[16], ns[24], nr[16], np[32];
    snprintf(n1, sizeof n1, "%+.0f%%", s->steer * 100);
    snprintf(n2, sizeof n2, "%3.0f%%", s->thr * 100);
    snprintf(n3, sizeof n3, "%3.0f%%", s->brk * 100);
    snprintf(ns, sizeof ns, "%ld", speed_kmh);
    snprintf(nr, sizeof nr, "%d", s->rtt);
    snprintf(np, sizeof np, "%llu", s->pkts);
    int fixed = 20 + 7 + (int)strlen(n1) + 6 + 1 + (int)strlen(n2) + 6 + 1 + (int)strlen(n3)
              + 3 + 6 + (int)strlen(ns) + 9 + (int)strlen(nr) + 3 + 4 + (int)strlen(np);
    int btn_len = n ? (int)n : 1;
    int sw = 21, tw = 10, bw = 10;
    while (sw + tw + bw + btn_len + fixed > budget) {
        if (sw > 5) sw--;
        else if (tw > 3 || bw > 3) { if (tw > 3) tw--; if (bw > 3) bw--; }
        else if (btn_len > 1) { btn_len = 1; snprintf(bs, sizeof bs, "-"); }
        else break;
    }
    bar(sb, sizeof sb, s->steer, sw, 1);
    bar(tb, sizeof tb, s->thr, tw, 0);
    bar(bb, sizeof bb, s->brk, bw, 0);
    printf("\r\x1b[K\x1b[36m[BRIDGE]\x1b[0m %s VJOY %s STEER %+.0f%%  THR \x1b[32m%s\x1b[0m %3.0f%%  BRK \x1b[31m%s\x1b[0m %3.0f%%  [%s] SPD %ldkm/h RTT %dms pkt=%llu",
           s->conn ? "\x1b[32mLINK\xE2\x97\x8F\x1b[0m" : "\x1b[31mLINK\xE2\x97\x8B\x1b[0m",
           sb, s->steer * 100, tb, s->thr * 100, bb, s->brk * 100, bs, speed_kmh, s->rtt, s->pkts);
    fflush(stdout);
}

static DWORD WINAPI timer_thread(LPVOID unused) {   /* failsafe + console + telemetry */
    (void)unused;
    HANDLE map = NULL; const char *shm = NULL;
    unsigned tick = 0;
    for (;; Sleep(100)) {
        Snap s = {0};
        EnterCriticalSection(&lock);
        apply_locked();
        if (tty) s = snap_locked();
        LeaveCriticalSection(&lock);
        if (tty) draw_status(&s);
        if (++tick % 10 == 1 && !shm) {
            map = OpenFileMappingA(FILE_MAP_READ, FALSE, "Local\\SimTelemetryETS2");
            if (map) {
                shm = (const char *)MapViewOfFile(map, FILE_MAP_READ, 0, 0, 0);
                if (shm) logmsg("[telemetry] attached");
                else { CloseHandle(map); map = NULL; }
            }
        }
        long spd = 0;
        if (shm) {
            unsigned rev; float ms;
            memcpy(&rev, shm + 8, 4); memcpy(&ms, shm + 24, 4);
            if (rev == 5) {
                tel_available = 1;
                if (ms > -2.f && ms < 150.f) spd = lrint(fabsf(ms) * 3.6f);
                tel_flags = 0;
                if ((unsigned char)shm[582]) tel_flags |= 1;    /* parkBrake */
                if ((unsigned char)shm[588]) tel_flags |= 2;    /* blinkerLeftOn */
                if ((unsigned char)shm[589]) tel_flags |= 4;    /* blinkerRightOn */
                if ((unsigned char)shm[586]) tel_flags |= 256;  /* blinkerLeftActive (lamp phase) */
                if ((unsigned char)shm[587]) tel_flags |= 512;  /* blinkerRightActive (lamp phase) */
                if ((unsigned char)shm[590]) tel_flags |= 8;    /* lightsParking */
                if ((unsigned char)shm[591]) tel_flags |= 16;   /* lightsBeamLow */
                if ((unsigned char)shm[592]) tel_flags |= 32;   /* lightsBeamHigh */
                if ((unsigned char)shm[581]) tel_flags |= 64;   /* wipers */
                if ((unsigned char)shm[585]) tel_flags |= 128;  /* engineEnabled */
                memcpy((void *)&tel_fuel, shm + 88, 4);
                memcpy((void *)&tel_fuelcap, shm + 92, 4);
                memcpy((void *)&tel_fuelcons, shm + 100, 4);
                memcpy((void *)&tel_route_m, shm + 872, 4);
                if (tel_fuel < 0) tel_fuel = 0;
                if (tel_fuelcap < 0) tel_fuelcap = 0;
                if (tel_fuelcons < 0) tel_fuelcons = 0;
                if (tel_route_m < 0) tel_route_m = 0;
            } else tel_available = 0;
        } else tel_available = 0;
        speed_kmh = spd;
    }
    return 0;
}

static BOOL WINAPI ctrl_handler(DWORD type) {
    (void)type;
    EnterCriticalSection(&lock); release_locked(); LeaveCriticalSection(&lock);
    if (vj_dev != INVALID_HANDLE_VALUE) CloseHandle(vj_dev);
    logmsg("[bridge] released, bye");
    _exit(0);
    return TRUE;
}

static int find_vjoy_path(UINT dev, wchar_t *path, DWORD cch) {
    HDEVINFO h = SetupDiGetClassDevsW(&GUID_VJOY_IFACE, NULL, NULL, DIGCF_PRESENT | DIGCF_DEVICEINTERFACE);
    if (h == INVALID_HANDLE_VALUE) return 0;
    wchar_t suffix[32];
    swprintf(suffix, 32, L"device_%03u", dev);
    size_t sl = wcslen(suffix);
    SP_DEVICE_INTERFACE_DATA d;
    memset(&d, 0, sizeof(d));
    d.cbSize = sizeof(d);
    int found = 0;
    for (DWORD i = 0; SetupDiEnumDeviceInterfaces(h, NULL, &GUID_VJOY_IFACE, i, &d); i++) {
        DWORD req = 0;
        SetupDiGetDeviceInterfaceDetailW(h, &d, NULL, 0, &req, NULL);
        PSP_DEVICE_INTERFACE_DETAIL_DATA_W det = (PSP_DEVICE_INTERFACE_DETAIL_DATA_W)HeapAlloc(GetProcessHeap(), HEAP_ZERO_MEMORY, req);
        if (!det) continue;
        det->cbSize = sizeof(*det);
        if (SetupDiGetDeviceInterfaceDetailW(h, &d, det, req, NULL, NULL)) {
            size_t len = wcslen(det->DevicePath);
            if (len >= sl && _wcsicmp(det->DevicePath + len - sl, suffix) == 0) {
                wcsncpy(path, det->DevicePath, cch - 1);
                path[cch - 1] = 0;
                found = 1;
            }
        }
        HeapFree(GetProcessHeap(), 0, det);
        if (found) break;
    }
    SetupDiDestroyDeviceInfoList(h);
    return found;
}

static int vjoy_driver_installed(void) {
    SC_HANDLE m = OpenSCManagerW(NULL, NULL, SC_MANAGER_CONNECT);
    if (!m) return 0;
    SC_HANDLE s = OpenServiceW(m, L"vjoy", SERVICE_QUERY_STATUS);
    int ok = s != NULL;
    if (s) CloseServiceHandle(s);
    CloseServiceHandle(m);
    return ok;
}

static int vjoy_query_status(HANDLE f) {          /* driver: 0 own, 1 free, 2 busy, 3 miss; -1 unknown */
    ULONG out = 0xEEEEEEEE; DWORD ob = 0; BYTE dev = (BYTE)DEV;
    if (DeviceIoControl(f, IOCTL_GET_DEV_STAT, NULL, 0, &out, sizeof(out), &ob, NULL) && ob >= 4) return (int)out;
    out = 0xEEEEEEEE; ob = 0;
    if (DeviceIoControl(f, IOCTL_GET_DEV_STAT, &dev, 1, &out, sizeof(out), &ob, NULL) && ob >= 4) return (int)out;
    return -1;
}

static int vjoy_button_count(void) {              /* best effort via HID caps of the VID_1234 device */
    HDEVINFO h = SetupDiGetClassDevsW(&GUID_HID_IFACE, NULL, NULL, DIGCF_PRESENT | DIGCF_DEVICEINTERFACE);
    if (h == INVALID_HANDLE_VALUE) return -1;
    HANDLE f = INVALID_HANDLE_VALUE;
    SP_DEVICE_INTERFACE_DATA d;
    memset(&d, 0, sizeof(d));
    d.cbSize = sizeof(d);
    for (DWORD i = 0; f == INVALID_HANDLE_VALUE && SetupDiEnumDeviceInterfaces(h, NULL, &GUID_HID_IFACE, i, &d); i++) {
        DWORD req = 0;
        SetupDiGetDeviceInterfaceDetailW(h, &d, NULL, 0, &req, NULL);
        PSP_DEVICE_INTERFACE_DETAIL_DATA_W det = (PSP_DEVICE_INTERFACE_DETAIL_DATA_W)HeapAlloc(GetProcessHeap(), HEAP_ZERO_MEMORY, req);
        if (!det) continue;
        det->cbSize = sizeof(*det);
        if (SetupDiGetDeviceInterfaceDetailW(h, &d, det, req, NULL, NULL)) {
            HANDLE t = CreateFileW(det->DevicePath, GENERIC_READ | GENERIC_WRITE, FILE_SHARE_READ | FILE_SHARE_WRITE, NULL, OPEN_EXISTING, 0, NULL);
            if (t != INVALID_HANDLE_VALUE) {
                HIDD_ATTRIBUTES a;
                memset(&a, 0, sizeof(a));
                a.Size = sizeof(a);
                if (HidD_GetAttributes(t, &a) && a.VendorID == 0x1234) f = t; else CloseHandle(t);
            }
        }
        HeapFree(GetProcessHeap(), 0, det);
    }
    SetupDiDestroyDeviceInfoList(h);
    if (f == INVALID_HANDLE_VALUE) return -1;
    int count = -1;
    PHIDP_PREPARSED_DATA pp = NULL; HIDP_CAPS caps;
    if (HidD_GetPreparsedData(f, &pp) && pp && HidP_GetCaps(pp, &caps) == 0 && caps.NumberInputButtonCaps) {
        USHORT n = caps.NumberInputButtonCaps;
        HIDP_BUTTON_CAPS *bc = calloc(n, sizeof(*bc));
        if (bc && HidP_GetButtonCaps(HidP_Input, bc, &n, pp) == 0) {
            count = 0;
            for (USHORT k = 0; k < n; k++) count += bc[k].IsRange ? (bc[k].Range.UsageMax - bc[k].Range.UsageMin + 1) : 1;
        }
        free(bc);
    }
    if (pp) HidD_FreePreparsedData(pp);
    CloseHandle(f);
    return count;
}

static int vjoy_try_open(void) {
    if (vj_dev != INVALID_HANDLE_VALUE) return VJ_OK;
    wchar_t path[1024];
    if (!find_vjoy_path(DEV, path, 1024))
        return vjoy_driver_installed() ? VJ_NO_DEVICE : VJ_NO_DRIVER;
    HANDLE f = CreateFileW(path, GENERIC_READ | GENERIC_WRITE, 0, NULL, OPEN_EXISTING, 0, NULL);
    if (f == INVALID_HANDLE_VALUE) {
        DWORD e = GetLastError();
        if (e == ERROR_ACCESS_DENIED || e == ERROR_SHARING_VIOLATION) return VJ_BUSY;
        return vjoy_driver_installed() ? VJ_NO_DEVICE : VJ_NO_DRIVER;
    }
    int st = vjoy_query_status(f);
    if (st == 2) { CloseHandle(f); return VJ_BUSY; }
    if (st == 3) { CloseHandle(f); return VJ_NO_DEVICE; }
    vj_dev = f;
    memset(&vj_pos, 0, sizeof(vj_pos));
    vj_pos.bDevice = (BYTE)DEV;
    vj_pos.wThrottle = vj_pos.wRudder = vj_pos.wAileron = 1;
    vj_pos.wAxisX = 16384; vj_pos.wAxisY = 1; vj_pos.wAxisZ = 1;
    vj_pos.wAxisXRot = vj_pos.wAxisYRot = vj_pos.wAxisZRot = 1;
    vj_pos.wSlider = vj_pos.wDial = 1;
    vj_pos.wWheel = vj_pos.wAccelerator = vj_pos.wBrake = vj_pos.wClutch = vj_pos.wSteering = 1;
    vj_pos.wAxisVX = vj_pos.wAxisVY = 1;
    vj_pos.wAxisVZ = vj_pos.wAxisVBRX = vj_pos.wAxisVBRY = vj_pos.wAxisVBRZ = 1;
    ax_sent[0] = 16384; ax_sent[1] = 1; ax_sent[2] = 1; btn_sent = 0;
    DWORD ob = 0;
    DeviceIoControl(f, IOCTL_RESET_DEV, NULL, 0, NULL, 0, &ob, NULL);   /* best effort */
    vj_push();                                                          /* neutral state */
    int nb = vjoy_button_count();
    if (nb >= 0 && nb < B_COUNT) fprintf(stderr, "[bridge] warning: %d buttons, need %d\n", nb, B_COUNT);
    return VJ_OK;
}

static int is_elevated(void) {
    HANDLE tok = NULL;
    if (!OpenProcessToken(GetCurrentProcess(), TOKEN_QUERY, &tok)) return 0;
    TOKEN_ELEVATION el; DWORD len = 0;
    BOOL ok = GetTokenInformation(tok, TokenElevation, &el, sizeof(el), &len);
    CloseHandle(tok);
    return ok && el.TokenIsElevated;
}

static int extract_installer_w(const wchar_t *outpath, wchar_t *actual, DWORD actual_cch) {
    HRSRC r = FindResourceW(NULL, MAKEINTRESOURCEW(VJOY_SETUP_RESOURCE), MAKEINTRESOURCEW(10)); /* RT_RCDATA */
    if (!r) {
        fprintf(stderr, "[bridge] This build has no embedded vJoy installer.\n"
                        "Install it manually: https://github.com/BrunnerInnovation/vJoy/releases/download/v2.2.2.0/vJoySetup_v2.2.2.0_Win10_Win11.exe\n");
        return -1;
    }
    DWORD size = SizeofResource(NULL, r);
    const void *data = LockResource(LoadResource(NULL, r));
    wchar_t path[MAX_PATH];
    if (outpath && *outpath) { wcsncpy(path, outpath, MAX_PATH - 1); path[MAX_PATH - 1] = 0; }
    else {
        if (!GetTempPathW(MAX_PATH, path)) return -1;
        wcscat(path, L"phonewheel-vjoy-setup.exe");
    }
    HANDLE f = CreateFileW(path, GENERIC_WRITE, 0, NULL, CREATE_ALWAYS, FILE_ATTRIBUTE_NORMAL, NULL);
    if (f == INVALID_HANDLE_VALUE) return -1;
    DWORD written = 0;
    BOOL ok = WriteFile(f, data, size, &written, NULL);
    CloseHandle(f);
    if (!ok || written != size) return -1;
    if (actual) { wcsncpy(actual, path, actual_cch - 1); actual[actual_cch - 1] = 0; }
    fprintf(stdout, "[bridge] extracted vJoy setup (%lu bytes) -> %ls\n", (unsigned long)size, path);
    fflush(stdout);
    return 0;
}

static int vjoy_configure_device(void) {          /* Device 1 only (DEV==1): descriptor IS the config */
    HKEY k = NULL;
    if (RegCreateKeyExW(HKEY_LOCAL_MACHINE, L"SYSTEM\\CurrentControlSet\\Services\\vJoy\\Parameters\\Device01",
                        0, NULL, REG_OPTION_NON_VOLATILE, KEY_SET_VALUE, NULL, &k, NULL) != ERROR_SUCCESS) return -1;
    DWORD sz = (DWORD)sizeof(VJOY_DEVICE01_DESCRIPTOR);
    LONG r1 = RegSetValueExW(k, L"HidReportDescriptor", 0, REG_BINARY, VJOY_DEVICE01_DESCRIPTOR, sz);
    LONG r2 = RegSetValueExW(k, L"HidReportDescriptorSize", 0, REG_DWORD, (const BYTE *)&sz, sizeof(sz));
    RegCloseKey(k);
    return (r1 == ERROR_SUCCESS && r2 == ERROR_SUCCESS) ? 0 : -1;
}

static int vjoy_restart_service(void) {
    SC_HANDLE m = OpenSCManagerW(NULL, NULL, SC_MANAGER_ALL_ACCESS);
    if (!m) return -1;
    SC_HANDLE s = OpenServiceW(m, L"vjoy", SERVICE_STOP | SERVICE_START | SERVICE_QUERY_STATUS);
    if (!s) { CloseServiceHandle(m); return -1; }
    SERVICE_STATUS ss;
    ControlService(s, SERVICE_CONTROL_STOP, &ss);
    for (int i = 0; i < 50; i++) {
        if (!QueryServiceStatus(s, &ss) || ss.dwCurrentState == SERVICE_STOPPED) break;
        Sleep(200);
    }
    StartServiceW(s, 0, NULL);
    int running = 0;
    for (int i = 0; i < 50; i++) {
        if (!QueryServiceStatus(s, &ss)) break;
        if (ss.dwCurrentState == SERVICE_RUNNING) { running = 1; break; }
        Sleep(200);
    }
    CloseServiceHandle(s);
    CloseServiceHandle(m);
    return running ? 0 : -1;
}

static int vjoy_do_install(void) {                /* elevated child: install + configure. 0 ok, 10 needs reboot, 1 fail, 2 not elevated */
    if (!is_elevated()) { fprintf(stderr, "[bridge] --vjoy-bootstrap needs administrator rights (UAC).\n"); return 2; }
    fprintf(stdout, "[bridge] Installing vJoy driver (BrunnerInnovation vJoy 2.2.2.0, MIT License - Copyright (c) 2017 Shaul Eizikovich)...\n");
    fflush(stdout);
    wchar_t setup[MAX_PATH] = {0};
    if (extract_installer_w(NULL, setup, MAX_PATH) != 0) return 1;
    wchar_t logp[MAX_PATH];
    GetTempPathW(MAX_PATH, logp);
    wcscat(logp, L"phonewheel-vjoy-setup.log");
    wchar_t cmd[MAX_PATH * 3];
    swprintf(cmd, MAX_PATH * 3, L"\"%s\" /VERYSILENT /SUPPRESSMSGBOXES /NORESTART /LOG=\"%s\"", setup, logp);
    STARTUPINFOW si;
    memset(&si, 0, sizeof(si));
    si.cb = sizeof(si);
    PROCESS_INFORMATION pi;
    if (!CreateProcessW(NULL, cmd, NULL, NULL, FALSE, 0, NULL, NULL, &si, &pi)) {
        fprintf(stderr, "[bridge] could not run vJoy setup (err %lu). Log: %ls\n", GetLastError(), logp);
        DeleteFileW(setup);
        return 1;
    }
    WaitForSingleObject(pi.hProcess, INFINITE);
    DWORD ec = 1;
    GetExitCodeProcess(pi.hProcess, &ec);
    CloseHandle(pi.hThread);
    CloseHandle(pi.hProcess);
    DeleteFileW(setup);
    int reboot = (ec == 3010 || ec == 1641);
    if (ec != 0 && !reboot) {
        fprintf(stderr, "[bridge] vJoy setup failed (exit %lu). Log: %ls\n", (unsigned long)ec, logp);
        return 1;
    }
    fprintf(stdout, "[bridge] vJoy driver installed. Configuring device %d (axes X/Z/Rz, 16 buttons)...\n", DEV);
    fflush(stdout);
    if (vjoy_configure_device() != 0) { fprintf(stderr, "[bridge] device configuration failed (registry access).\n"); return 1; }
    if (vjoy_restart_service() != 0) {
        fprintf(stderr, "[bridge] could not restart the vJoy service%s.\n", reboot ? " (reboot likely required)" : "");
        return reboot ? 10 : 1;
    }
    fprintf(stdout, "[bridge] vJoy device %d configured and ready.\n", DEV);
    fflush(stdout);
    return 0;
}

static int vjoy_bootstrap_flow(int cur_status) {  /* parent: elevated child or in-process. 0 ok, 10 reboot, else fail */
    fprintf(stderr, "[bridge] %s.\n", cur_status == VJ_NO_DRIVER
        ? "vJoy driver is not installed on this PC"
        : "vJoy device 1 is not configured on this PC");
    if (is_elevated()) return vjoy_do_install();
    fprintf(stdout, "[bridge] Requesting administrator rights for one-time vJoy install...\n");
    fflush(stdout);
    wchar_t self[MAX_PATH];
    GetModuleFileNameW(NULL, self, MAX_PATH);
    wchar_t params[96];
    wcscpy(params, L"--vjoy-bootstrap");
    if (console) wcscat(params, L" --console");
    SHELLEXECUTEINFOW sei;
    memset(&sei, 0, sizeof(sei));
    sei.cbSize = sizeof(sei);
    sei.fMask = SEE_MASK_NOCLOSEPROCESS;
    sei.lpVerb = L"runas";
    sei.lpFile = self;
    sei.lpParameters = params;
    sei.nShow = SW_SHOWNORMAL;
    if (!ShellExecuteExW(&sei)) {
        if (GetLastError() == ERROR_CANCELLED) fprintf(stderr, "[bridge] Cancelled at the UAC prompt.\n");
        fprintf(stderr, "[bridge] Manual install: https://github.com/BrunnerInnovation/vJoy/releases/download/v2.2.2.0/vJoySetup_v2.2.2.0_Win10_Win11.exe\n");
        return 1;
    }
    WaitForSingleObject(sei.hProcess, INFINITE);
    DWORD ec = 1;
    GetExitCodeProcess(sei.hProcess, &ec);
    CloseHandle(sei.hProcess);
    return (int)ec;
}

int main(int argc, char **argv) {
    const char *extract_path = NULL;
    int bootstrap = 0, extract = 0;
    for (int i = 1; i < argc; i++) {
        if (!strcmp(argv[i], "--console")) console = 1;
        else if (!strcmp(argv[i], "--vjoy-bootstrap")) bootstrap = 1;
        else if (!strcmp(argv[i], "--extract-vjoy-setup")) {
            extract = 1;
            if (i + 1 < argc && argv[i + 1][0] != '-') extract_path = argv[++i];
        }
    }
    if (extract) {
        wchar_t wp[MAX_PATH] = {0};
        if (extract_path) MultiByteToWideChar(CP_ACP, 0, extract_path, -1, wp, MAX_PATH);
        return extract_installer_w(extract_path ? wp : NULL, NULL, 0) == 0 ? 0 : 1;
    }
    if (bootstrap) return vjoy_do_install();
    HANDLE out = GetStdHandle(STD_OUTPUT_HANDLE);
    tty = console && GetFileType(out) == FILE_TYPE_CHAR && GetConsoleWindow() != NULL;
    if (tty) {
        DWORD m = 0;
        if (GetConsoleMode(out, &m)) SetConsoleMode(out, m | ENABLE_VIRTUAL_TERMINAL_PROCESSING);
        SetConsoleOutputCP(CP_UTF8);
    }
    WSADATA wsa;
    if (WSAStartup(MAKEWORD(2, 2), &wsa)) return 1;
    SetPriorityClass(GetCurrentProcess(), ABOVE_NORMAL_PRIORITY_CLASS);
    InitializeCriticalSectionAndSpinCount(&lock, 4000);
    int vs = vjoy_try_open();
    if (vs == VJ_NO_DRIVER || vs == VJ_NO_DEVICE) {
        int br = vjoy_bootstrap_flow(vs);
        if (br == 10) {
            fprintf(stderr, "[bridge] vJoy installed, but Windows needs a reboot before the driver loads. Reboot, then run the bridge again.\n");
            return 1;
        }
        if (br != 0) return 1;
        for (int t = 0; t < 20 && vs != VJ_OK; t++) { Sleep(500); vs = vjoy_try_open(); }
    }
    if (vs == VJ_BUSY) {
        fprintf(stderr, "[bridge] vJoy device %d is busy - another bridge/feeder owns it. Close it first.\n", DEV);
        return 1;
    }
    if (vs != VJ_OK) {
        fprintf(stderr, "[bridge] vJoy device %d unavailable (status=%d). If vJoy is installed, run vJoyConf once and enable device 1, or delete/re-run this bridge to retry setup.\n", DEV, vs);
        return 1;
    }
    SetConsoleCtrlHandler(ctrl_handler, TRUE);
    logmsg("[bridge] vJoy %d | udp %d | beacon %d | timeout %dms", DEV, PORT, BEACON_PORT, TIMEOUT_MS);
    DWORD (WINAPI *workers[])(LPVOID) = { udp_thread, beacon_thread, timer_thread };
    for (size_t i = 0; i < sizeof workers / sizeof *workers; i++) {
        HANDLE h = CreateThread(NULL, 0, workers[i], NULL, 0, NULL);
        if (h) CloseHandle(h);
    }
    while (!fatal) Sleep(200);
    return 1;
}