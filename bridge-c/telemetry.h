/* ETS2/ATS telemetry reader (SimTelemetryETS2 rev5 shared-memory subset). */
#ifndef PHONEWHEEL_TELEMETRY_H
#define PHONEWHEEL_TELEMETRY_H
#include "platform.h"

#ifdef __cplusplus
extern "C" {
#endif

/* Flags: 1 parkBrake, 2 blinkerLeftOn, 4 blinkerRightOn, 8 lightsParking, 16 lightsBeamLow,
 *        32 lightsBeamHigh, 64 wipers, 128 engineEnabled, 256 blinkerLeftActive (lamp
 *        phase), 512 blinkerRightActive (lamp phase). (Mirror of Protocol TF_* on the phone.) */
extern volatile LONG tel_available, tel_flags;
extern volatile LONG speed_kmh;
extern volatile float tel_fuel, tel_fuelcap, tel_fuelcons, tel_route_m;

/* Attach (once per second until success) + poll the shared memory; updates the
 * values above. Call every timer tick with the monotonically increasing tick count. */
void telemetry_tick(unsigned tick);
#ifdef __cplusplus
}
#endif
#endif /* PHONEWHEEL_TELEMETRY_H */
