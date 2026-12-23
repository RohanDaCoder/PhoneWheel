/* ---- vJoy driver client (no DLL) ----
 * Reimplemented from BrunnerInnovation/vJoy inc/public.h (MIT License,
 * Copyright (c) 2017 Shaul Eizikovich - see vJoy-LICENSE.txt):
 * one control interface per device (GUID_DEVINTERFACE_VJOY, path suffix
 * "device_NNN"); positions are pushed as one JOYSTICK_POSITION_V3 struct
 * via LOAD_POSITIONS. Axis map: X->wAxisX, Z->wAxisZ, Rz->wAxisZRot. */
#include "vjoy.h"
#include "protocol.h"   /* B_* button bits, TIMEOUT_MS */
#include "state.h"
#include "util.h"

static const GUID GUID_VJOY_IFACE = {0x781EF630,0x72B2,0x11d2,{0xB8,0x52,0x00,0xC0,0x4F,0xAD,0x51,0x01}};
static const GUID GUID_HID_IFACE  = {0x4D1E55B2,0xF16F,0x11CF,{0x88,0xCB,0x00,0x11,0x11,0x00,0x00,0x30}};
#define IOCTL_LOAD_POSITIONS CTL_CODE(FILE_DEVICE_UNKNOWN, 0x910, METHOD_BUFFERED, FILE_WRITE_ACCESS)
#define IOCTL_GET_DEV_STAT   CTL_CODE(FILE_DEVICE_UNKNOWN, 0x91D, METHOD_BUFFERED, FILE_ANY_ACCESS)
#define IOCTL_RESET_DEV      CTL_CODE(FILE_DEVICE_UNKNOWN, 0x91F, METHOD_BUFFERED, FILE_ANY_ACCESS)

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

static const UCHAR BTN_ID[B_COUNT] = {2, 3, 9, 4, 5, 6, 1, 7, 8, 10, 11};
static HANDLE vj_dev = INVALID_HANDLE_VALUE;

/* Backend token advertised in the HELLO/beacon text (see protocol.h). */
const char *BRIDGE_MODE = "VJOY";
static JoyPosV3 vj_pos;
static unsigned btn_sent;
static int ax_sent[3] = {-1, -1, -1};

static void vj_push(void) {
    DWORD ob = 0;
    if (vj_dev != INVALID_HANDLE_VALUE)
        DeviceIoControl(vj_dev, IOCTL_LOAD_POSITIONS, &vj_pos, sizeof(vj_pos), NULL, 0, &ob, NULL);
}

static int axis_val(double v) { return (int)lrint(1.0 + clampd(v, 0, 1) * 32767.0); }

void apply_locked(void) {                    /* no smoothing: touch is already clean */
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

void release_locked(void) {
    vj_pos.wAxisX = 16384; vj_pos.wAxisZ = 1; vj_pos.wAxisZRot = 1; vj_pos.lButtons = 0;
    vj_push();
    ax_sent[0] = 16384; ax_sent[1] = 1; ax_sent[2] = 1;
    btn_sent = 0;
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

int vjoy_try_open(void) {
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

void vjoy_close(void) {
    if (vj_dev != INVALID_HANDLE_VALUE) CloseHandle(vj_dev);
}
