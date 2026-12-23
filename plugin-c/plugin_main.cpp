/* SCS plugin entry points and the shared worker runtime.
 *
 * One DLL exports both APIs (scs_input_init/shutdown for input,
 * scs_telemetry_init/shutdown for telemetry). The SDK readme states the
 * order of the two initializations is undefined, so whichever runs first
 * starts the GW3T UDP + beacon workers through a refcount, and the last
 * shutdown stops them. Background threads never call SDK functions; all
 * game interaction happens on the game main thread inside the entry points
 * and the registered callbacks (see the design doc). */
#include "platform.h"
#include "scssdk_input.h"
#include "scssdk_telemetry.h"
#include "eurotrucks2/scssdk_eut2.h"
#include "eurotrucks2/scssdk_input_eut2.h"
#include "eurotrucks2/scssdk_telemetry_eut2.h"
#include "amtrucks/scssdk_ats.h"
#include "amtrucks/scssdk_input_ats.h"
#include "amtrucks/scssdk_telemetry_ats.h"
#include "scs_logging.h"
#include "input_device.h"
#include "telemetry_sub.h"
#include "state.h"
#include "udp.h"
#include "beacon.h"
#include "protocol.h"

#include <string.h>

namespace {

volatile LONG runtime_refs = 0;   /* number of active SCS APIs in this DLL */
HANDLE worker_handles[2] = {NULL, NULL};

void reset_link_state(void) {
    /* Same values as the static initializer in state.c, so a re-init cycle
     * (sdk reinit) starts from a clean link snapshot. */
    EnterCriticalSection(&lock);
    in.steer = 0; in.thr = 0; in.brk = 0; in.btn = 0; in.rtt = 0;
    in.ts = -1; in.last_ts = -1; in.seen = 0; in.pkts = 0;
    snprintf(in.ip, sizeof in.ip, "-");
    LeaveCriticalSection(&lock);
}

void workers_stop(void) {
    pw_stop = 1;
    for (int i = 0; i < 2; i++) {
        if (worker_handles[i]) {
            /* Bounded wait: the workers poll with a 250 ms timeout, so this
             * normally returns immediately; never stall the game forever. */
            if (WaitForSingleObject(worker_handles[i], 2000) != WAIT_OBJECT_0)
                scs_logging::write(SCS_LOG_TYPE_warning, "worker join timed out");
            CloseHandle(worker_handles[i]);
            worker_handles[i] = NULL;
        }
    }
    DeleteCriticalSection(&lock);   /* re-created by the next start */
    WSACleanup();
}

BOOL workers_start(void) {   /* runtime_refs == 1 on entry */
    fatal = 0;
    pw_stop = 0;
    WSADATA wsa;
    if (WSAStartup(MAKEWORD(2, 2), &wsa)) {
        scs_logging::writef(SCS_LOG_TYPE_error, "WSAStartup failed (%d)", WSAGetLastError());
        return FALSE;
    }
    state_init();
    reset_link_state();
    worker_handles[0] = CreateThread(NULL, 0, udp_thread, NULL, 0, NULL);
    worker_handles[1] = CreateThread(NULL, 0, beacon_thread, NULL, 0, NULL);
    if (!worker_handles[0] || !worker_handles[1]) {
        scs_logging::writef(SCS_LOG_TYPE_error, "worker thread creation failed (%lu)", GetLastError());
        workers_stop();
        return FALSE;
    }
    scs_logging::writef(SCS_LOG_TYPE_message,
                        "GW3T v3 link: udp %d, beacon %d, backend %s", PORT, BEACON_PORT, BRIDGE_MODE);
    return TRUE;
}

BOOL runtime_acquire(void) {
    if (InterlockedIncrement(&runtime_refs) != 1) return TRUE;   /* already running */
    if (workers_start()) return TRUE;
    InterlockedDecrement(&runtime_refs);
    return FALSE;
}

void runtime_release(void) {
    if (InterlockedDecrement(&runtime_refs) != 0) return;
    workers_stop();
}

void log_game_compat(const scs_sdk_init_params_v100_t &common) {
    const char *const id = common.game_id ? common.game_id : "?";
    scs_logging::writef(SCS_LOG_TYPE_message, "game '%s' %u.%u",
                        id,
                        (unsigned)SCS_GET_MAJOR_VERSION(common.game_version),
                        (unsigned)SCS_GET_MINOR_VERSION(common.game_version));
    if (strcmp(id, SCS_GAME_ID_EUT2) != 0 && strcmp(id, SCS_GAME_ID_ATS) != 0)
        scs_logging::write(SCS_LOG_TYPE_warning, "unsupported game; channels and mixes may be missing");
}

} // namespace

/* ---- Input API (see scssdk_input.h) ---- */

SCSAPI_RESULT scs_input_init(const scs_u32_t version, const scs_input_init_params_t *const params) {
    if (version != SCS_INPUT_VERSION_1_00 || !params) return SCS_RESULT_unsupported;
    const scs_input_init_params_v100_t *const version_params =
        static_cast<const scs_input_init_params_v100_t *>(params);

    scs_logging::initialize(version_params->common.log);
    log_game_compat(version_params->common);

    if (!runtime_acquire()) return SCS_RESULT_generic_error;
    if (!input_device_start(*version_params)) {
        scs_logging::write(SCS_LOG_TYPE_error, "unable to register the input device");
        runtime_release();
        return SCS_RESULT_generic_error;
    }
    return SCS_RESULT_ok;
}

SCSAPI_VOID scs_input_shutdown(void) {
    input_device_stop();
    runtime_release();
}

/* ---- Telemetry API (see scssdk_telemetry.h) ---- */

SCSAPI_RESULT scs_telemetry_init(const scs_u32_t version, const scs_telemetry_init_params_t *const params) {
    if ((version != SCS_TELEMETRY_VERSION_1_00 && version != SCS_TELEMETRY_VERSION_1_01) || !params)
        return SCS_RESULT_unsupported;
    const scs_telemetry_init_params_v100_t *const version_params =
        static_cast<const scs_telemetry_init_params_v100_t *>(params);

    scs_logging::initialize(version_params->common.log);
    log_game_compat(version_params->common);

    if (!runtime_acquire()) return SCS_RESULT_generic_error;
    if (!telemetry_sub_start(*version_params)) {
        scs_logging::write(SCS_LOG_TYPE_error, "telemetry subscription setup failed");
        runtime_release();
        return SCS_RESULT_generic_error;
    }
    return SCS_RESULT_ok;
}

SCSAPI_VOID scs_telemetry_shutdown(void) {
    telemetry_sub_stop();
    runtime_release();
}

/* ---- Cleanup ---- */

BOOL APIENTRY DllMain(HMODULE module, DWORD reason_for_call, LPVOID reserved) {
    (void)reserved;
    if (reason_for_call == DLL_PROCESS_ATTACH)
        DisableThreadLibraryCalls(module);
    else if (reason_for_call == DLL_PROCESS_DETACH)
        pw_stop = 1;   /* last resort if shutdown never ran; the process is going away */
    return TRUE;
}
