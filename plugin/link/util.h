/* Tiny shared math helpers. */
#ifndef PHONEWHEEL_UTIL_H
#define PHONEWHEEL_UTIL_H

static inline double clampd(double v, double lo, double hi) { return v < lo ? lo : v > hi ? hi : v; }

#endif /* PHONEWHEEL_UTIL_H */
