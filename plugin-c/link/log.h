/* Logging hook shared by the link modules: the SCS plugin defines logmsg in
 * bridge_glue.cpp and forwards it into the game log. */
#ifndef PHONEWHEEL_LOG_H
#define PHONEWHEEL_LOG_H

void logmsg(const char *fmt, ...);

#endif /* PHONEWHEEL_LOG_H */
