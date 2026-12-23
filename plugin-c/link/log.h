/* Logging hook shared by the link modules: the SCS plugin defines logmsg in
 * bridge_glue.cpp and forwards it into the game log. */
#ifndef PHONEWHEEL_LOG_H
#define PHONEWHEEL_LOG_H

#ifdef __cplusplus
extern "C" {
#endif

void logmsg(const char *fmt, ...);

#ifdef __cplusplus
}
#endif
#endif /* PHONEWHEEL_LOG_H */
