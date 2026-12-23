/* Glue between the shared bridge-c modules and the SCS plugin runtime:
 * backend identity, the no-op push hooks for the pull-model input path,
 * console logging redirected into the game log, and log storage. */
#include "platform.h"
#include "scssdk.h"
#include "scs_logging.h"
#include "console.h"   /* logmsg declaration (definition lives here for the DLL) */
#include "vjoy.h"      /* apply_locked / release_locked declarations */

namespace scs_logging {

/* Written on the game main thread during init before the workers start and
 * cleared in shutdown after they joined, so plain access is race-free. */
static scs_log_t g_log = NULL;

void initialize(scs_log_t log) { g_log = log; }
void shutdown(void) { g_log = NULL; }

void write(scs_log_type_t type, const char *message) {
    scs_log_t log = g_log;
    if (!log || !message) return;
    char prefixed[512];
    snprintf(prefixed, sizeof prefixed, "[phonewheel] %s", message);
    log(type, prefixed);
}

void writef(scs_log_type_t type, const char *fmt, ...) {
    char message[480];
    va_list ap;
    va_start(ap, fmt);
    vsnprintf(message, sizeof message, fmt, ap);
    va_end(ap);
    write(type, message);
}

} // namespace scs_logging

/* Console log of the shared C modules, redirected into the game log. */
extern "C" void logmsg(const char *fmt, ...) {
    char message[480];
    va_list ap;
    va_start(ap, fmt);
    vsnprintf(message, sizeof message, fmt, ap);
    va_end(ap);
    scs_logging::write(SCS_LOG_TYPE_message, message);
}

/* Backend token advertised in the HELLO/beacon text (see protocol.h).
 * The phone validates only the protocol number, never this token. */
const char *BRIDGE_MODE = "SCS";

/* The SCS input API pulls state once per frame through the registered event
 * callback, so there is no push-style output engine in the DLL: ingest()
 * calls these under the lock and the next frame's callback picks the state
 * up. The 300 ms link failsafe lives in the callback (stale link reports
 * neutral targets). */
void apply_locked(void) {}
void release_locked(void) {}
