/* CI smoke test for phonewheel-scs.dll without the game.
 *
 * - loads the DLL and resolves the four exports
 * - runs scs_telemetry_init with mock registration functions, then feeds
 *   channel/config values through the recorded callbacks
 * - runs scs_input_init with a mock register_device, then drives the
 *   per-frame event callback (resync, change-only, stale-link failsafe)
 * - sends real GW3T packets to 127.0.0.1:42424 and checks the HELLO reply
 *   carries the fed telemetry
 * - shuts both APIs down, then repeats a full cycle in the opposite init
 *   order (SDK init order is undefined; the runtime is refcounted)
 *
 * Exit code 0 = pass. Usage: test_mock.exe [path-to-phonewheel-scs.dll] */

#include "platform.h"
#include "scssdk_input.h"
#include "scssdk_telemetry.h"
#include "eurotrucks2/scssdk_eut2.h"
#include "eurotrucks2/scssdk_telemetry_eut2.h"
#include "protocol.h"   /* Bin packet, B_* bits, PORT */

#include <string.h>

static int g_failures = 0;

static void check(int cond, const char *what) {
    printf("%s: %s\n", cond ? "PASS" : "FAIL", what);
    if (!cond) g_failures++;
}

/* ---- game-side fakes ---- */

static void SCSAPIFUNC mock_log(const scs_log_type_t type, const scs_string_t message) {
    printf("[game-log %d] %s\n", (int)type, message);
}

struct ChanReg {
    char name[64];
    scs_value_type_t type;
    scs_telemetry_channel_callback_t cb;
    scs_context_t ctx;
};
static ChanReg g_chans[32];
static int g_nchan = 0;
static scs_telemetry_event_callback_t g_config_cb = NULL;

static scs_result_t SCSAPIFUNC mock_register_for_event(const scs_event_t event,
                                                       const scs_telemetry_event_callback_t callback,
                                                       const scs_context_t context) {
    (void)context;
    if (event == SCS_TELEMETRY_EVENT_configuration) g_config_cb = callback;
    return SCS_RESULT_ok;
}

static scs_result_t SCSAPIFUNC mock_register_for_channel(const scs_string_t name, const scs_u32_t index,
                                                         const scs_value_type_t type, const scs_u32_t flags,
                                                         const scs_telemetry_channel_callback_t callback,
                                                         const scs_context_t context) {
    (void)flags;
    if (index != SCS_U32_NIL || g_nchan >= (int)(sizeof g_chans / sizeof g_chans[0]))
        return SCS_RESULT_invalid_parameter;
    snprintf(g_chans[g_nchan].name, sizeof g_chans[0].name, "%s", name ? name : "?");
    g_chans[g_nchan].type = type;
    g_chans[g_nchan].cb = callback;
    g_chans[g_nchan].ctx = context;
    g_nchan++;
    return SCS_RESULT_ok;
}

static scs_input_device_t g_device;
static scs_input_device_input_t g_inputs[32];
static int g_have_device = 0;

static scs_result_t SCSAPIFUNC mock_register_device(const scs_input_device_t *const device_info) {
    if (!device_info || device_info->input_count == 0 || device_info->input_count > 32)
        return SCS_RESULT_invalid_parameter;
    g_device = *device_info;   /* the game fully processes the struct during the call */
    memcpy(g_inputs, device_info->inputs, device_info->input_count * sizeof g_inputs[0]);
    g_device.inputs = g_inputs;
    g_have_device = 1;
    return SCS_RESULT_ok;
}

static const ChanReg *find_chan(const char *name) {
    for (int i = 0; i < g_nchan; i++)
        if (strcmp(g_chans[i].name, name) == 0) return &g_chans[i];
    return NULL;
}

static void feed_float(const char *name, const float v) {
    const ChanReg *c = find_chan(name);
    if (!c || !c->cb) { check(0, "channel not registered"); return; }
    scs_value_t value;
    memset(&value, 0, sizeof value);
    value.type = SCS_VALUE_TYPE_float;
    value.value_float.value = v;
    c->cb(name, SCS_U32_NIL, &value, c->ctx);
}

static void feed_bool(const char *name, const scs_u8_t v) {
    const ChanReg *c = find_chan(name);
    if (!c || !c->cb) { check(0, "channel not registered"); return; }
    scs_value_t value;
    memset(&value, 0, sizeof value);
    value.type = SCS_VALUE_TYPE_bool;
    value.value_bool.value = v;
    c->cb(name, SCS_U32_NIL, &value, c->ctx);
}

/* ---- helpers ---- */

typedef scs_result_t (SCSAPIFUNC *init_fn_t)(scs_u32_t, const void *);
typedef void (SCSAPIFUNC *shutdown_fn_t)(void);

static void fill_common(scs_sdk_init_params_v100_t &common) {
    common.game_name = "Euro Truck Simulator 2";
    common.game_id = SCS_GAME_ID_EUT2;
    common.game_version = SCS_TELEMETRY_EUT2_GAME_VERSION_CURRENT;
    common.log = mock_log;
}

static Bin make_packet(const uint32_t seq, const double steer, const double thr, const double brk,
                       const unsigned btn) {
    Bin b;
    memset(&b, 0, sizeof b);
    memcpy(b.magic, "GW3T", 4);
    b.seq = seq;
    b.ts = (long long)GetTickCount64();
    b.steer = (float)steer;
    b.thr = (float)thr;
    b.brk = (float)brk;
    b.btn = btn;
    b.rtt = 20;
    b.flags = 0;
    b.proto = 3;
    return b;
}

/* Send packets until a HELLO (or timeout) is received; returns the line. */
static int get_hello(SOCKET s, const Bin *pkt, char *out, size_t cap) {
    for (int attempt = 0; attempt < 30; attempt++) {
        sendto(s, (const char *)pkt, sizeof *pkt, 0, NULL, 0);
        for (;;) {
            WSAPOLLFD pfd = { s, POLLIN, 0 };
            if (WSAPoll(&pfd, 1, 100) <= 0) break;
            char buf[256];
            int n = recvfrom(s, buf, sizeof buf - 1, 0, NULL, NULL);
            if (n <= 0) break;
            buf[n] = 0;
            if (strncmp(buf, "HELLO", 5) == 0) {
                snprintf(out, cap, "%s", buf);
                return 1;
            }
            /* ignore PONG and stray datagrams */
        }
    }
    return 0;
}

/* Drive one frame exactly like the game: the FIRST call carries the frame
 * flags (first_in_frame [+ first_after_activation]); subsequent calls in
 * the same frame come with no flags; the frame ends at not_found. */
static int expect_events(scs_input_event_callback_t cb, scs_context_t ctx, const uint32_t frame_flags,
                         int max_events, scs_input_event_t *events) {
    int n = 0;
    uint32_t flags = frame_flags;
    for (;;) {
        scs_input_event_t ev;
        memset(&ev, 0, sizeof ev);
        if (cb(&ev, flags, ctx) != SCS_RESULT_ok) break;
        flags = 0;
        if (n < max_events) events[n] = ev;
        n++;
        if (n > 64) break;
    }
    return n;
}

static const char *input_name(const scs_input_event_t *ev) {
    return g_have_device && ev->input_index < g_device.input_count
        ? g_device.inputs[ev->input_index].name : "?";
}

static void dump_events(const scs_input_event_t *ev, const int n) {
    for (int i = 0; i < n && i < 20; i++) {
        const scs_value_type_t t =
            g_have_device && ev[i].input_index < g_device.input_count
                ? g_device.inputs[ev[i].input_index].value_type : SCS_VALUE_TYPE_INVALID;
        char val[32];
        if (t == SCS_VALUE_TYPE_float) snprintf(val, sizeof val, "%.3f", ev[i].value_float.value);
        else snprintf(val, sizeof val, "%u", (unsigned)ev[i].value_bool.value);
        printf("  ev[%d] %s = %s\n", i, input_name(&ev[i]), val);
    }
}

/* ---- test cycle (order: telemetry first, or input first) ---- */

static void run_cycle(HMODULE dll, const char *order_name, int telemetry_first) {
    printf("--- cycle: %s ---\n", order_name);
/* GetProcAddress returns FARPROC; the direct function-pointer cast is the
 * canonical Windows pattern and trips -Wcast-function-type, so silence it
 * locally (same approach as the mingw-w64 headers). */
#pragma GCC diagnostic push
#pragma GCC diagnostic ignored "-Wcast-function-type"
    init_fn_t input_init = (init_fn_t)GetProcAddress(dll, "scs_input_init");
    shutdown_fn_t input_shutdown = (shutdown_fn_t)GetProcAddress(dll, "scs_input_shutdown");
    init_fn_t telemetry_init = (init_fn_t)GetProcAddress(dll, "scs_telemetry_init");
    shutdown_fn_t telemetry_shutdown = (shutdown_fn_t)GetProcAddress(dll, "scs_telemetry_shutdown");
#pragma GCC diagnostic pop
    check(input_init && input_shutdown && telemetry_init && telemetry_shutdown, "all four exports resolved");

    g_nchan = 0;
    g_config_cb = NULL;
    g_have_device = 0;

    scs_telemetry_init_params_v100_t tel_params;
    memset(&tel_params, 0, sizeof tel_params);
    fill_common(tel_params.common);
    tel_params.register_for_event = mock_register_for_event;
    tel_params.unregister_from_event = NULL;
    tel_params.register_for_channel = mock_register_for_channel;
    tel_params.unregister_from_channel = NULL;

    scs_input_init_params_v100_t in_params;
    memset(&in_params, 0, sizeof in_params);
    fill_common(in_params.common);
    in_params.register_device = mock_register_device;

    scs_result_t r_tel = SCS_RESULT_ok, r_in = SCS_RESULT_ok;
    if (telemetry_first) {
        r_tel = telemetry_init(SCS_TELEMETRY_VERSION_1_01, &tel_params);
        r_in = input_init(SCS_INPUT_VERSION_1_00, &in_params);
    } else {
        r_in = input_init(SCS_INPUT_VERSION_1_00, &in_params);
        r_tel = telemetry_init(SCS_TELEMETRY_VERSION_1_01, &tel_params);
    }
    check(r_tel == SCS_RESULT_ok, "scs_telemetry_init ok");
    check(r_in == SCS_RESULT_ok, "scs_input_init ok");

    /* 1. telemetry: all channels registered */
    check(g_nchan == 14, "14 telemetry channels registered");
    check(find_chan("truck.speed") && find_chan("truck.brake.parking") &&
              find_chan("truck.lblinker") && find_chan("truck.rblinker") &&
              find_chan("truck.light.lblinker") && find_chan("truck.light.rblinker") &&
              find_chan("truck.light.parking") && find_chan("truck.light.beam.low") &&
              find_chan("truck.light.beam.high") && find_chan("truck.wipers") &&
              find_chan("truck.engine.enabled") && find_chan("truck.fuel.amount") &&
              find_chan("truck.fuel.consumption.average") && find_chan("truck.navigation.distance"),
          "expected channel names registered");
    check(g_config_cb != NULL, "configuration event registered");

    /* feed values: speed 25 m/s -> 90 km/h; flags park(1)+IL(2)+low(16)+wipers(64)=83 */
    feed_float("truck.speed", 25.0f);
    feed_bool("truck.brake.parking", 1);
    feed_bool("truck.lblinker", 1);
    feed_bool("truck.light.beam.low", 1);
    feed_bool("truck.wipers", 1);
    feed_float("truck.fuel.amount", 123.4f);
    feed_float("truck.fuel.consumption.average", 0.35f);
    feed_float("truck.navigation.distance", 15432.0f);
    if (g_config_cb) {
        scs_named_value_t attrs[3];
        memset(attrs, 0, sizeof attrs);
        attrs[0].name = "fuel.capacity";
        attrs[0].index = SCS_U32_NIL;
        attrs[0].value.type = SCS_VALUE_TYPE_float;
        attrs[0].value.value_float.value = 600.0f;
        attrs[1].name = "rpm_limit";
        attrs[1].index = SCS_U32_NIL;
        attrs[1].value.type = SCS_VALUE_TYPE_float;
        attrs[1].value.value_float.value = 2500.0f;
        attrs[2].name = NULL;
        scs_telemetry_configuration_t cfg = { "truck", attrs };
        g_config_cb(SCS_TELEMETRY_EVENT_configuration, &cfg, NULL);
    }

    /* 2. input: device registered with the expected mixes */
    check(g_have_device, "input device registered");
    if (g_have_device) {
        check(strcmp(g_device.name, "phonewheel") == 0, "device name is 'phonewheel'");
        check(g_device.type == SCS_INPUT_DEVICE_TYPE_semantical, "device is semantical");
        check(g_device.input_count == 14, "device has 14 inputs");
        check(g_device.input_event_callback != NULL, "event callback present");
        static const char *const expected[14] = {
            "steering", "aforward", "abackward", "lblinker", "rblinker", "flasher4way",
            "horn", "light", "hblight", "cam1", "cam2", "cam3", "parkingbrake", "quicksave",
        };
        int mixes_ok = 1;
        for (uint32_t i = 0; i < g_device.input_count && i < 14; i++)
            if (strcmp(g_device.inputs[i].name, expected[i]) != 0) mixes_ok = 0;
        check(mixes_ok, "input mixes match the PhoneWheel mapping");
        int types_ok = 1;
        for (uint32_t i = 0; i < 3; i++)
            if (g_device.inputs[i].value_type != SCS_VALUE_TYPE_float) types_ok = 0;
        for (uint32_t i = 3; i < g_device.input_count; i++)
            if (g_device.inputs[i].value_type != SCS_VALUE_TYPE_bool) types_ok = 0;
        check(types_ok, "3 float axes + 11 bool buttons");
    }

    /* 3. UDP round trip: GW3T in, HELLO out with the fed telemetry */
    SOCKET s = socket(AF_INET, SOCK_DGRAM, IPPROTO_UDP);
    struct sockaddr_in dst;
    memset(&dst, 0, sizeof dst);
    dst.sin_family = AF_INET;
    dst.sin_port = htons(PORT);
    dst.sin_addr.s_addr = htonl(0x7F000001);   /* 127.0.0.1 */
    connect(s, (struct sockaddr *)&dst, sizeof dst);

    Bin pkt = make_packet(1, 0.5, 0.7, 0.2, (1u << B_IL) | (1u << B_HB));
    char hello[256];
    int got = get_hello(s, &pkt, hello, sizeof hello);
    check(got, "HELLO received for a valid GW3T packet");
    if (got) {
        printf("HELLO line: %s", hello);
        /* HELLO <mode> <speed> <proto> <ver> <avail> <flags> <fuel> <cap> <cons> <route> */
        char mode[32];
        long spd = 0, avail = 0, flags = 0;
        int proto = 0;
        char ver[32];
        double fuel = 0, cap = 0, cons = 0, route = 0;
        int n = sscanf(hello, "HELLO %31s %ld %d %31s %ld %ld %lf %lf %lf %lf",
                       mode, &spd, &proto, ver, &avail, &flags, &fuel, &cap, &cons, &route);
        check(n == 10, "HELLO has 10 fields");
        check(strcmp(mode, "SCS") == 0, "HELLO backend token is SCS");
        check(spd == 90, "HELLO speed 90 km/h (25 m/s)");
        check(proto == 3, "HELLO protocol 3");
        check(avail == 1, "HELLO telemetry available");
        check(flags == 83, "HELLO flags 83 (park+IL+low+wipers)");
        check(fuel == 123.0, "HELLO fuel 123 (123.4 L)");
        check(cap == 600.0, "HELLO fuel capacity 600 L (config event)");
        check(cons == 35.00, "HELLO consumption 35.00 L/100km (0.35 L/km)");
        check(route == 15432.0, "HELLO route 15432 m");
    }

    /* 4. input pull: resync frame emits all 14 inputs with packet values */
    if (g_have_device && g_device.input_event_callback) {
        scs_input_event_t ev[64];
        int n = expect_events(g_device.input_event_callback, g_device.callback_context,
                              SCS_INPUT_EVENT_CALLBACK_FLAG_first_in_frame |
                                  SCS_INPUT_EVENT_CALLBACK_FLAG_first_after_activation,
                              64, ev);
        check(n == 14, "resync frame emits 14 events");
        if (n != 14) dump_events(ev, n);
        float steer = 0, thr = 0, brk = 0;
        int lblinker = 0, parkingbrake = 0;
        for (int i = 0; i < n && i < 64; i++) {
            const char *nm = input_name(&ev[i]);
            if (!strcmp(nm, "steering")) steer = ev[i].value_float.value;
            if (!strcmp(nm, "aforward")) thr = ev[i].value_float.value;
            if (!strcmp(nm, "abackward")) brk = ev[i].value_float.value;
            if (!strcmp(nm, "lblinker")) lblinker = ev[i].value_bool.value;
            if (!strcmp(nm, "parkingbrake")) parkingbrake = ev[i].value_bool.value;
        }
        check(steer > 0.4999f && steer < 0.5001f, "steering event = 0.5");
        check(thr > 0.6999f && thr < 0.7001f, "throttle event = 0.7");
        check(brk > 0.1999f && brk < 0.2001f, "brake event = 0.2");
        check(lblinker == 1, "left indicator button = 1 (B_IL)");
        check(parkingbrake == 1, "parking brake button = 1 (B_HB)");

        /* unchanged frame: no events */
        Sleep(150);
        n = expect_events(g_device.input_event_callback, g_device.callback_context,
                          SCS_INPUT_EVENT_CALLBACK_FLAG_first_in_frame, 64, ev);
        check(n == 0, "unchanged frame emits no events");

        /* changed packet: only the changed axis is re-emitted */
        Bin pkt2 = make_packet(2, 0.5, 0.8, 0.2, (1u << B_IL) | (1u << B_HB));
        sendto(s, (const char *)&pkt2, sizeof pkt2, 0, NULL, 0);
        Sleep(150);
        n = expect_events(g_device.input_event_callback, g_device.callback_context,
                          SCS_INPUT_EVENT_CALLBACK_FLAG_first_in_frame, 64, ev);
        check(n == 1 && strcmp(input_name(&ev[0]), "aforward") == 0 &&
                  ev[0].value_float.value > 0.7999f && ev[0].value_float.value < 0.8001f,
              "changed frame re-emits only throttle = 0.8");

        /* stale link (TIMEOUT_MS = 300): neutral targets re-emitted */
        Sleep(450);
        n = expect_events(g_device.input_event_callback, g_device.callback_context,
                          SCS_INPUT_EVENT_CALLBACK_FLAG_first_in_frame, 64, ev);
        int neutral_ok = (n == 5);   /* steer, thr, brk + the two held buttons */
        for (int i = 0; i < n && i < 64; i++) {
            const char *nm = input_name(&ev[i]);
            if (!strcmp(nm, "steering") || !strcmp(nm, "aforward") || !strcmp(nm, "abackward"))
                neutral_ok = neutral_ok && ev[i].value_float.value == 0.0f;
            else if (!strcmp(nm, "lblinker") || !strcmp(nm, "parkingbrake"))
                neutral_ok = neutral_ok && ev[i].value_bool.value == 0;
            else
                neutral_ok = 0;
        }
        check(neutral_ok, "stale link releases axes and buttons (300 ms failsafe)");
        if (!neutral_ok) dump_events(ev, n);
    }

    closesocket(s);

    /* 5. version gate: wrong packet gets no HELLO */
    /* (checked implicitly by protocol.c's fail-closed logic; the ingest unit
     * is shared with the vJoy bridge and covered by its smoke test) */

    /* 6. shutdown (reverse of init order within the cycle) */
    if (telemetry_first) {
        telemetry_shutdown();
        input_shutdown();
    } else {
        input_shutdown();
        telemetry_shutdown();
    }
    Sleep(300);   /* workers observe pw_stop within 250 ms */
    printf("--- cycle %s done ---\n", order_name);
}

int main(int argc, char **argv) {
    const char *dll_path = (argc > 1) ? argv[1] : "phonewheel-scs.dll";
    WSADATA wsa;
    if (WSAStartup(MAKEWORD(2, 2), &wsa)) return 2;

    HMODULE dll = LoadLibraryA(dll_path);
    check(dll != NULL, "DLL loads");
    if (!dll) {
        printf("cannot load %s (error %lu)\n", dll_path, GetLastError());
        return 1;
    }

    run_cycle(dll, "telemetry-init-first", 1);
    run_cycle(dll, "input-init-first", 0);

    FreeLibrary(dll);
    WSACleanup();
    printf(g_failures ? "RESULT: %d FAILURE(S)\n" : "RESULT: ALL PASS\n", g_failures);
    return g_failures ? 1 : 0;
}
