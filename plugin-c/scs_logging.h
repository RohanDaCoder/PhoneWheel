/* Game log storage shared by both SCS API entry points (pattern from the
 * SDK examples / ETS2LA scs-sdk-controller). Set on the game main thread
 * during initialization before the workers start, cleared after they join. */
#ifndef PHONEWHEEL_SCS_LOGGING_H
#define PHONEWHEEL_SCS_LOGGING_H

#include "scssdk.h"

namespace scs_logging {

void initialize(scs_log_t log);
void shutdown(void);
void write(scs_log_type_t type, const char *message);
void writef(scs_log_type_t type, const char *fmt, ...);

} // namespace scs_logging

#endif /* PHONEWHEEL_SCS_LOGGING_H */
