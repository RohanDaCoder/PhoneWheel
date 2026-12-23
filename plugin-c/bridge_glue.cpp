/* Glue between the shared link modules and the SCS plugin runtime:
 * backend identity, console logging redirected into the game log, and log
 * storage. */
#include "platform.h"
#include "scssdk.h"
#include "scs_logging.h"
#include "log.h"      /* logmsg declaration (definition lives here for the DLL) */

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
