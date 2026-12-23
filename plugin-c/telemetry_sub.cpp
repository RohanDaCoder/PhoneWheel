/* Direct SCS telemetry subscriptions replacing the shared-memory poller.
 *
 * Implements the tel_* globals declared in bridge-c/telemetry.h with the
 * same names, types and flag meanings, so udp.c's HELLO composition is
 * unchanged. Channel names, types and units are verified against the SDK
 * 1.17 headers — see the mapping table in the design doc. */
#include "platform.h"
#include "scssdk_telemetry.h"
#include "eurotrucks2/scssdk_telemetry_eut2.h"   /* channel + config name macros */
#include "scs_logging.h"
#include "telemetry_sub.h"
#include "telemetry.h"

#include <string.h>

/* Definitions for the declarations in bridge-c/telemetry.h. */
volatile LONG tel_available = 0, tel_flags = 0;
volatile LONG speed_kmh = 0;
volatile float tel_fuel = 0, tel_fuelcap = 0, tel_fuelcons = 0, tel_route_m = 0;

namespace {

enum SlotKind {
    SLOT_SPEED,   /* truck.speed, m/s → km/h */
    SLOT_FLAG,    /* boolean → one TF_* bit */
    SLOT_FUEL,    /* truck.fuel.amount, liters */
    SLOT_CONS,    /* truck.fuel.consumption.average, L/km → L/100km */
    SLOT_ROUTE,   /* truck.navigation.distance, meters */
};

struct ChannelReg {
    const char *name;    /* channel name (SDK macro value) */
    scs_value_type_t type;
    uint8_t slot;        /* SlotKind */
    uint32_t flag;       /* TF_* bit for SLOT_FLAG */
};

/* TF_* bit numbers mirror bridge-c/telemetry.h. blinkerLeftOn/RightOn are
 * the logical (steady) channels, ...Active the lamp-phase channels — the
 * documented SDK semantics (see design doc for the legacy-name note). */
const ChannelReg kRegs[] = {
    {SCS_TELEMETRY_TRUCK_CHANNEL_speed,                    SCS_VALUE_TYPE_float, SLOT_SPEED, 0},
    {SCS_TELEMETRY_TRUCK_CHANNEL_parking_brake,            SCS_VALUE_TYPE_bool,  SLOT_FLAG,  0x001},
    {SCS_TELEMETRY_TRUCK_CHANNEL_lblinker,                 SCS_VALUE_TYPE_bool,  SLOT_FLAG,  0x002},
    {SCS_TELEMETRY_TRUCK_CHANNEL_rblinker,                 SCS_VALUE_TYPE_bool,  SLOT_FLAG,  0x004},
    {SCS_TELEMETRY_TRUCK_CHANNEL_light_parking,            SCS_VALUE_TYPE_bool,  SLOT_FLAG,  0x008},
    {SCS_TELEMETRY_TRUCK_CHANNEL_light_low_beam,           SCS_VALUE_TYPE_bool,  SLOT_FLAG,  0x010},
    {SCS_TELEMETRY_TRUCK_CHANNEL_light_high_beam,          SCS_VALUE_TYPE_bool,  SLOT_FLAG,  0x020},
    {SCS_TELEMETRY_TRUCK_CHANNEL_wipers,                   SCS_VALUE_TYPE_bool,  SLOT_FLAG,  0x040},
    {SCS_TELEMETRY_TRUCK_CHANNEL_engine_enabled,           SCS_VALUE_TYPE_bool,  SLOT_FLAG,  0x080},
    {SCS_TELEMETRY_TRUCK_CHANNEL_light_lblinker,           SCS_VALUE_TYPE_bool,  SLOT_FLAG,  0x100},
    {SCS_TELEMETRY_TRUCK_CHANNEL_light_rblinker,           SCS_VALUE_TYPE_bool,  SLOT_FLAG,  0x200},
    {SCS_TELEMETRY_TRUCK_CHANNEL_fuel,                     SCS_VALUE_TYPE_float, SLOT_FUEL,  0},
    {SCS_TELEMETRY_TRUCK_CHANNEL_fuel_average_consumption, SCS_VALUE_TYPE_float, SLOT_CONS,  0},
    {SCS_TELEMETRY_TRUCK_CHANNEL_navigation_distance,      SCS_VALUE_TYPE_float, SLOT_ROUTE, 0},
};
enum { REG_COUNT = (int)(sizeof kRegs / sizeof kRegs[0]) };

void set_flag(const uint32_t bit, const int on) {
    /* Only the game main thread writes tel_flags (SDK callback guarantee);
     * the UDP thread reads it when composing HELLO. */
    LONG f = tel_flags;
    if (on) f |= (LONG)bit;
    else f &= ~(LONG)bit;
    tel_flags = f;
}

static float value_as_float(const scs_value_t *const v) {
    return (v && v->type == SCS_VALUE_TYPE_float) ? v->value_float.value : 0.0f;
}

void SCSAPIFUNC channel_cb(const scs_string_t name, const scs_u32_t index,
                           const scs_value_t *const value, const scs_context_t context) {
    (void)name;   /* dispatch is by registration context */
    (void)index;
    const ChannelReg *const r = static_cast<const ChannelReg *>(context);
    switch (r->slot) {
    case SLOT_SPEED: {
        /* Speedometer speed in m/s, negative = reverse; same sanity window
         * as the legacy shared-memory reader. NULL = unavailable → 0. */
        const float ms = value_as_float(value);
        speed_kmh = (ms > -2.0f && ms < 150.0f) ? (LONG)lrint(fabsf(ms) * 3.6f) : 0;
        break;
    }
    case SLOT_FLAG: {
        const int on = (value && value->type == SCS_VALUE_TYPE_bool && value->value_bool.value) ? 1 : 0;
        set_flag(r->flag, on);
        break;
    }
    case SLOT_FUEL: {
        const float f = value_as_float(value);
        tel_fuel = f > 0.0f ? f : 0.0f;
        break;
    }
    case SLOT_CONS: {
        /* SDK unit is liters/km; the phone formats "L/100km" — convert. */
        const float f = value_as_float(value);
        tel_fuelcons = f > 0.0f ? f * 100.0f : 0.0f;
        break;
    }
    case SLOT_ROUTE: {
        const float f = value_as_float(value);
        tel_route_m = f > 0.0f ? f : 0.0f;
        break;
    }
    }
}

void SCSAPIFUNC config_cb(const scs_event_t event, const void *const event_info,
                          const scs_context_t context) {
    (void)event;
    (void)context;
    const scs_telemetry_configuration_t *const cfg =
        static_cast<const scs_telemetry_configuration_t *>(event_info);
    if (!cfg || !cfg->id || strcmp(cfg->id, SCS_TELEMETRY_CONFIG_truck) != 0) return;
    for (const scs_named_value_t *a = cfg->attributes; a && a->name; ++a) {
        if (strcmp(a->name, SCS_TELEMETRY_CONFIG_ATTRIBUTE_fuel_capacity) == 0 &&
            a->value.type == SCS_VALUE_TYPE_float) {
            const float f = a->value.value_float.value;
            tel_fuelcap = f > 0.0f ? f : 0.0f;   /* fuel tank capacity in liters */
        }
    }
}

} // namespace

bool telemetry_sub_start(const scs_telemetry_init_params_v100_t &params) {
    /* Registered from scs_telemetry_init (allowed there); the initial
     * configuration is delivered before any other callback, so fuel
     * capacity arrives right after init succeeds. */
    if (params.register_for_event(SCS_TELEMETRY_EVENT_configuration, config_cb, NULL) != SCS_RESULT_ok)
        scs_logging::write(SCS_LOG_TYPE_warning,
                           "configuration event registration failed; fuel capacity will stay 0");

    /* no_value: the callback also runs with value == NULL when a channel is
     * currently unavailable, which resets the field to its off state. */
    uint32_t ok = 0;
    for (int i = 0; i < REG_COUNT; i++) {
        const scs_result_t res = params.register_for_channel(
            kRegs[i].name, SCS_U32_NIL, kRegs[i].type,
            SCS_TELEMETRY_CHANNEL_FLAG_no_value, channel_cb,
            const_cast<ChannelReg *>(&kRegs[i]));
        if (res == SCS_RESULT_ok) {
            ok++;
        } else {
            /* Removal of a channel is a compatible change; assume default. */
            scs_logging::writef(SCS_LOG_TYPE_warning, "channel '%s' unavailable (%d); defaulting",
                                kRegs[i].name, (int)res);
        }
    }

    tel_available = 1;
    scs_logging::writef(SCS_LOG_TYPE_message, "subscribed to %u/%d telemetry channels",
                        ok, REG_COUNT);
    return true;
}

void telemetry_sub_stop(void) {
    /* Channels and events are unregistered automatically at API shutdown. */
    tel_available = 0;
    tel_flags = 0;
    speed_kmh = 0;
    tel_fuel = 0;
    tel_fuelcap = 0;
    tel_fuelcons = 0;
    tel_route_m = 0;
}
