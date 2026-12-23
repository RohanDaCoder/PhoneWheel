/* SCS native input device for PhoneWheel.
 *
 * Registers one semantical device ("phonewheel") with 14 inputs — 3 float
 * axes (steering, throttle, brake) and 11 bool buttons matching the phone's
 * B_* bits — and serves the game's per-frame pull through the event
 * callback: on first_in_frame the GW3T link state is snapshotted under the
 * shared lock and changed inputs are emitted; a stale link (>300 ms without
 * packets) reports neutral targets. Mix names verified against the game's
 * controls.sii via ETS2LA/scs-sdk-controller (see the design doc). */
#include "platform.h"
#include "scssdk_input.h"
#include "scs_logging.h"
#include "input_device.h"
#include "state.h"
#include "protocol.h"   /* B_* button bits, TIMEOUT_MS */
#include "util.h"

#include <string.h>

namespace {

enum { INPUT_COUNT = 14, AXIS_COUNT = 3, BTN_FIRST = AXIS_COUNT };

struct InputSpec {
    const char *mix;       /* semantical mix name in controls.sii */
    const char *display;   /* shown to the user */
    scs_value_type_t type;
};

/* Order: 3 axes, then the B_* button bit order (il, ir, hz, horn, lights,
 * dip, cam1, cam2, cam3, hb, f5). */
const InputSpec kInputs[INPUT_COUNT] = {
    {"steering",     "Steering",        SCS_VALUE_TYPE_float},
    {"aforward",     "Throttle",        SCS_VALUE_TYPE_float},
    {"abackward",    "Brake",           SCS_VALUE_TYPE_float},
    {"lblinker",     "Left indicator",  SCS_VALUE_TYPE_bool},
    {"rblinker",     "Right indicator", SCS_VALUE_TYPE_bool},
    {"flasher4way",  "Hazard lights",   SCS_VALUE_TYPE_bool},
    {"horn",         "Horn",            SCS_VALUE_TYPE_bool},
    {"light",        "Lights",          SCS_VALUE_TYPE_bool},
    {"hblight",      "High beam",       SCS_VALUE_TYPE_bool},
    {"cam1",         "Camera 1",        SCS_VALUE_TYPE_bool},
    {"cam2",         "Camera 2",        SCS_VALUE_TYPE_bool},
    {"cam3",         "Camera 3",        SCS_VALUE_TYPE_bool},
    {"parkingbrake", "Parking brake",   SCS_VALUE_TYPE_bool},
    {"quicksave",    "Quick save",      SCS_VALUE_TYPE_bool},
};

static uint32_t float_bits(const float f) {
    uint32_t u;
    memcpy(&u, &f, sizeof u);
    return u;
}

struct Device {
    scs_input_device_input_t inputs[INPUT_COUNT];
    uint32_t sent[INPUT_COUNT];          /* last reported value (float bits / bool) */
    uint32_t pending_value[INPUT_COUNT];
    uint8_t pending_index[INPUT_COUNT];
    uint32_t pending_count;
    uint32_t cursor;
    bool started;

    bool start(const scs_input_init_params_v100_t &params) {
        memset(inputs, 0, sizeof inputs);
        memset(sent, 0, sizeof sent);
        pending_count = cursor = 0;
        for (uint32_t i = 0; i < INPUT_COUNT; i++) {
            inputs[i].name = kInputs[i].mix;
            inputs[i].display_name = kInputs[i].display;
            inputs[i].value_type = kInputs[i].type;
        }

        scs_input_device_t device;
        memset(&device, 0, sizeof device);
        device.name = "phonewheel";
        device.display_name = "PhoneWheel SDK Device";
        device.type = SCS_INPUT_DEVICE_TYPE_semantical;
        device.input_count = INPUT_COUNT;
        device.inputs = inputs;
        device.callback_context = this;
        device.input_active_callback = &Device::on_active;
        device.input_event_callback = &Device::on_event;

        if (params.register_device(&device) != SCS_RESULT_ok) return false;
        started = true;
        scs_logging::writef(SCS_LOG_TYPE_message,
                            "registered semantical input device 'phonewheel' (%d inputs, zero config)",
                            (int)INPUT_COUNT);
        return true;
    }

    void stop(void) {
        /* The game unregisters the device automatically; only reset so the
         * next init (sdk reinit cycle) resyncs every input. */
        started = false;
        memset(sent, 0, sizeof sent);
        pending_count = cursor = 0;
    }

    static void SCSAPIFUNC on_active(const scs_u8_t active, const scs_context_t context) {
        (void)context;
        scs_logging::writef(SCS_LOG_TYPE_message, "input device %s",
                            active ? "activated" : "deactivated");
    }

    /* Snapshot the link state and queue one event per changed input.
     * Runs on the game main thread; the lock is held only for the snapshot,
     * never during event delivery. */
    void begin_frame(const bool after_activation) {
        /* After (re)activation every input is reported so the game receives
         * the complete device state (the SDK example does the same). */
        const bool force = after_activation;
        if (force) memset(sent, 0, sizeof sent);

        EnterCriticalSection(&lock);
        const int conn = in.seen && GetTickCount64() - in.seen < TIMEOUT_MS;
        const double steer = conn ? in.steer : 0.0;
        const double thr = conn ? in.thr : 0.0;
        const double brk = conn ? in.brk : 0.0;
        const unsigned btn = conn ? in.btn : 0u;
        LeaveCriticalSection(&lock);

        const float axes[AXIS_COUNT] = {
            (float)clampd(steer, -1, 1),
            (float)clampd(thr, 0, 1),
            (float)clampd(brk, 0, 1),
        };

        pending_count = 0;
        cursor = 0;
        for (uint32_t i = 0; i < INPUT_COUNT; i++) {
            const uint32_t target = (i < AXIS_COUNT)
                ? float_bits(axes[i])
                : ((btn >> (i - BTN_FIRST)) & 1u);
            if (force || target != sent[i]) {
                sent[i] = target;
                pending_index[pending_count] = (uint8_t)i;
                pending_value[pending_count] = target;
                pending_count++;
            }
        }
    }

    static scs_result_t SCSAPIFUNC on_event(scs_input_event_t *const event_info,
                                            const scs_u32_t flags,
                                            const scs_context_t context) {
        Device *const d = static_cast<Device *>(context);
        if ((flags & SCS_INPUT_EVENT_CALLBACK_FLAG_first_in_frame) != 0)
            d->begin_frame((flags & SCS_INPUT_EVENT_CALLBACK_FLAG_first_after_activation) != 0);
        if (d->cursor >= d->pending_count) return SCS_RESULT_not_found;

        const uint32_t i = d->pending_index[d->cursor];
        const uint32_t v = d->pending_value[d->cursor];
        d->cursor++;

        event_info->input_index = i;
        if (i < AXIS_COUNT)
            memcpy(&event_info->value_float.value, &v, sizeof v);
        else
            event_info->value_bool.value = v ? 1 : 0;
        return SCS_RESULT_ok;
    }
};

Device g_device;

} // namespace

bool input_device_start(const scs_input_init_params_v100_t &params) {
    return g_device.start(params);
}

void input_device_stop(void) {
    g_device.stop();
}
