/*
 * ETS2 Touch Wheel bridge — entry point. phone --UDP 42424 (binary "GW3T")-->
 * this --> vJoy device 1 | beacon 42425.
 * Build: .\build_bridge.ps1  (embeds the official vJoy installer for first-run driver setup)
 *   or compile every bridge-c .c source with the manual gcc line in README.md
 * Usage: bridge-c/phonewheel-bridge.exe [--console]
 *        first run on a PC without vJoy installs the signed driver (UAC prompt), then runs.
 * Modules: state (link state), protocol (GW3T ingest), udp/beacon (transport),
 * vjoy (device client + output), vjoy_install (first-run driver bootstrap),
 * telemetry (ETS2 shm), console (log + status line), timer (100 ms ticks).
 */
#include "platform.h"
#include "console.h"
#include "state.h"
#include "protocol.h"
#include "udp.h"
#include "beacon.h"
#include "timer.h"
#include "vjoy.h"
#include "vjoy_install.h"

#ifndef ENABLE_VIRTUAL_TERMINAL_PROCESSING
#define ENABLE_VIRTUAL_TERMINAL_PROCESSING 0x0004
#endif

static BOOL WINAPI ctrl_handler(DWORD type) {
    (void)type;
    EnterCriticalSection(&lock); release_locked(); LeaveCriticalSection(&lock);
    vjoy_close();
    logmsg("[bridge] released, bye");
    _exit(0);
    return TRUE;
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
    state_init();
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
