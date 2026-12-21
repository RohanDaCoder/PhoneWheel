/* First-run vJoy bootstrap: embedded installer extraction, driver install
 * (elevated child), Device 1 configuration, service restart. Owner: vjoy_install.c. */
#ifndef PHONEWHEEL_VJOY_INSTALL_H
#define PHONEWHEEL_VJOY_INSTALL_H
#include "platform.h"

/* Write the embedded vJoy setup exe to `outpath` (or %TEMP%). 0 ok. */
int extract_installer_w(const wchar_t *outpath, wchar_t *actual, DWORD actual_cch);
/* Elevated child: install + configure. 0 ok, 10 needs reboot, 1 fail, 2 not elevated. */
int vjoy_do_install(void);
/* Parent: elevated child or in-process. 0 ok, 10 reboot, else fail. */
int vjoy_bootstrap_flow(int cur_status);
#endif /* PHONEWHEEL_VJOY_INSTALL_H */
