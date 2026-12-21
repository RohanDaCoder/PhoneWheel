#include "console.h"
#include "protocol.h"   /* B_* button bits, TIMEOUT_MS */
#include "state.h"
#include "telemetry.h"
#include "util.h"

int console, tty;
static const char *BTN_NAME[B_COUNT] = {"il","ir","hz","horn","lights","dip","cam1","cam2","cam3","hb","f5"};

void logmsg(const char *fmt, ...) {
    if (!console) return;
    if (tty) fputs("\r\x1b[K", stdout);
    va_list ap; va_start(ap, fmt); vfprintf(stdout, fmt, ap); va_end(ap);
    putchar('\n'); fflush(stdout);
}

Snap snap_locked(void) {
    int conn = in.seen && GetTickCount64() - in.seen < TIMEOUT_MS;
    return (Snap){ conn ? in.steer : 0, conn ? in.thr : 0, conn ? in.brk : 0,
                   conn ? in.btn : 0, conn, conn ? in.rtt : 0, in.pkts };
}

static void bar(char *out, size_t cap, double v, int w, int steer) {
    int pos = (int)lrint(steer ? (clampd(v, -1, 1) + 1) * 0.5 * (w - 1) : clampd(v, 0, 1) * w);
    size_t n = 0;
    for (int i = 0; i < w && n + 4 < cap; i++) {
        const char *g = steer ? (i == pos ? "\xE2\x97\x8F" : i == w / 2 ? "\xE2\x94\xBC" : "\xE2\x94\x80")
                              : (i < pos ? "\xE2\x96\x88" : "\xE2\x96\x91");
        n += (size_t)snprintf(out + n, cap - n, "%s", g);
    }
}

void draw_status(const Snap *s) {
    char sb[96], tb[48], bb[48], bs[128];
    size_t n = 0;
    for (int i = 0; i < B_COUNT; i++)
        if ((s->btn >> i) & 1) n += (size_t)snprintf(bs + n, sizeof bs - n, "%s%s", n ? " " : "", BTN_NAME[i]);
    if (!n) snprintf(bs, sizeof bs, "-");
    /* Fit the line to the terminal width so it never wraps (wrap + \r\x1b[K redraw = scroll spam).
     * Bar glyphs are 3-byte UTF-8 but 1 cell wide; budget counts cells. Shrink bars first,
     * then drop the button list, before accepting any overflow. */
    int budget = 120;
    CONSOLE_SCREEN_BUFFER_INFO csbi;
    if (GetConsoleScreenBufferInfo(GetStdHandle(STD_OUTPUT_HANDLE), &csbi) && csbi.dwSize.X > 0) budget = csbi.dwSize.X - 1;
    if (budget < 20) budget = 20;
    char n1[16], n2[16], n3[16], ns[24], nr[16], np[32];
    snprintf(n1, sizeof n1, "%+.0f%%", s->steer * 100);
    snprintf(n2, sizeof n2, "%3.0f%%", s->thr * 100);
    snprintf(n3, sizeof n3, "%3.0f%%", s->brk * 100);
    snprintf(ns, sizeof ns, "%ld", speed_kmh);
    snprintf(nr, sizeof nr, "%d", s->rtt);
    snprintf(np, sizeof np, "%llu", s->pkts);
    int fixed = 20 + 7 + (int)strlen(n1) + 6 + 1 + (int)strlen(n2) + 6 + 1 + (int)strlen(n3)
              + 3 + 6 + (int)strlen(ns) + 9 + (int)strlen(nr) + 3 + 4 + (int)strlen(np);
    int btn_len = n ? (int)n : 1;
    int sw = 21, tw = 10, bw = 10;
    while (sw + tw + bw + btn_len + fixed > budget) {
        if (sw > 5) sw--;
        else if (tw > 3 || bw > 3) { if (tw > 3) tw--; if (bw > 3) bw--; }
        else if (btn_len > 1) { btn_len = 1; snprintf(bs, sizeof bs, "-"); }
        else break;
    }
    bar(sb, sizeof sb, s->steer, sw, 1);
    bar(tb, sizeof tb, s->thr, tw, 0);
    bar(bb, sizeof bb, s->brk, bw, 0);
    printf("\r\x1b[K\x1b[36m[BRIDGE]\x1b[0m %s VJOY %s STEER %+.0f%%  THR \x1b[32m%s\x1b[0m %3.0f%%  BRK \x1b[31m%s\x1b[0m %3.0f%%  [%s] SPD %ldkm/h RTT %dms pkt=%llu",
           s->conn ? "\x1b[32mLINK\xE2\x97\x8F\x1b[0m" : "\x1b[31mLINK\xE2\x97\x8B\x1b[0m",
           sb, s->steer * 100, tb, s->thr * 100, bb, s->brk * 100, bs, speed_kmh, s->rtt, s->pkts);
    fflush(stdout);
}
