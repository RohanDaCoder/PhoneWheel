/* ETS2 telemetry (SimTelemetryETS2 rev5 subset; offsets from nlhans/ets2-sdk-plugin common header). */
#include "telemetry.h"
#include "console.h"

volatile LONG tel_available, tel_flags;
volatile LONG speed_kmh;
volatile float tel_fuel, tel_fuelcap, tel_fuelcons, tel_route_m;

static HANDLE map = NULL;
static const char *shm = NULL;

void telemetry_tick(unsigned tick) {
    if (tick % 10 == 1 && !shm) {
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
