/* Shared system includes and Win32 feature macros — include this first.
 * One definition of the winsock/windows ordering rules (winsock2.h must come
 * before windows.h; WIN32_LEAN_AND_MEAN and _WIN32_WINNT must be set before
 * both) instead of repeating them in every module. */
#ifndef PHONEWHEEL_PLATFORM_H
#define PHONEWHEEL_PLATFORM_H

#ifdef __cplusplus
extern "C" {
#endif

#define WIN32_LEAN_AND_MEAN
#ifndef _WIN32_WINNT
#define _WIN32_WINNT 0x0600
#endif

#include <winsock2.h>
#include <ws2tcpip.h>
#include <windows.h>
#include <mswsock.h>
#include <stdio.h>
#include <stdlib.h>
#include <stdarg.h>
#include <stdint.h>
#include <string.h>
#include <math.h>
#include <setupapi.h>
#include <hidsdi.h>
#include <shellapi.h>
#include <winioctl.h>
#include <wchar.h>

#ifdef __cplusplus
}
#endif

#endif /* PHONEWHEEL_PLATFORM_H */
