/* vJoy bootstrap: extract the embedded official signed installer, run it
 * elevated (UAC), write the Device 1 HID descriptor into the vJoy service
 * registry, and restart the service. */
#include "vjoy_install.h"
#include "console.h"
#include "vjoy.h"    /* DEV, VJ_NO_DRIVER */
#include "vjoy-descriptor.h" /* canonical Device 1 HID descriptor (vJoy, MIT) */

#define VJOY_SETUP_RESOURCE 101

static int is_elevated(void) {
    HANDLE tok = NULL;
    if (!OpenProcessToken(GetCurrentProcess(), TOKEN_QUERY, &tok)) return 0;
    TOKEN_ELEVATION el; DWORD len = 0;
    BOOL ok = GetTokenInformation(tok, TokenElevation, &el, sizeof(el), &len);
    CloseHandle(tok);
    return ok && el.TokenIsElevated;
}

int extract_installer_w(const wchar_t *outpath, wchar_t *actual, DWORD actual_cch) {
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

int vjoy_do_install(void) {                /* elevated child: install + configure. 0 ok, 10 needs reboot, 1 fail, 2 not elevated */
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

int vjoy_bootstrap_flow(int cur_status) {  /* parent: elevated child or in-process. 0 ok, 10 reboot, else fail */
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
