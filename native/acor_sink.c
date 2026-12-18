/* acor_sink: baca PCM stereo S16LE dari stdin -> tulis ke kartu ALSA (tinyalsa).
 * Dipakai ACOR Pipeline sebagai tujuan "ALSA (root)".
 * Pakai: acor_sink <card> <dev> [kanal=2] [rate=48000]
 * Kanal > 2: L/R masuk ke kanal 0 dan 1, sisanya diisi senyap.
 * Kanal = 1: L dan R dicampur jadi mono. */
#include "tinyalsa_min.h"
#include <stdio.h>
#include <stdlib.h>
#include <stdint.h>
#include <string.h>
#include <unistd.h>
#include <signal.h>
#include <errno.h>

#define FRAMES 256

static volatile sig_atomic_t running = 1;
static void on_sig(int s) { (void)s; running = 0; }

/* Baca persis n byte dari stdin. Return n, 0 kalau EOF di awal, -1 kalau galat/dihentikan. */
static int read_full(int fd, void *dst, size_t n) {
    size_t got = 0;
    while (got < n) {
        ssize_t r = read(fd, (char *)dst + got, n - got);
        if (r > 0) { got += (size_t)r; continue; }
        if (r == 0) return got == 0 ? 0 : -1;
        if (errno == EINTR) { if (!running) return -1; continue; }
        return -1;
    }
    return (int)n;
}

int main(int argc, char **argv) {
    if (argc < 3) {
        fprintf(stderr, "Pakai: %s <card> <dev> [kanal=2] [rate=48000]\n", argv[0]);
        return 2;
    }
    unsigned int card = (unsigned int)atoi(argv[1]);
    unsigned int dev  = (unsigned int)atoi(argv[2]);
    unsigned int ch   = (argc > 3) ? (unsigned int)atoi(argv[3]) : 2;
    unsigned int rate = (argc > 4) ? (unsigned int)atoi(argv[4]) : 48000;
    if (ch < 1 || ch > 32 || rate < 8000 || rate > 192000) {
        fprintf(stderr, "Parameter di luar batas (kanal 1..32, rate 8000..192000)\n");
        return 2;
    }

    struct sigaction sa;
    memset(&sa, 0, sizeof(sa));
    sa.sa_handler = on_sig;           /* tanpa SA_RESTART supaya read() terputus */
    sigaction(SIGINT, &sa, NULL);
    sigaction(SIGTERM, &sa, NULL);
    signal(SIGPIPE, SIG_IGN);

    struct pcm_config cfg = {
        .channels = ch,
        .rate = rate,
        .period_size = FRAMES,
        .period_count = 4,
        .format = PCM_FORMAT_S16_LE,
        .start_threshold = 0,
        .stop_threshold = 0
    };
    struct pcm *out = pcm_open(card, dev, PCM_OUT, &cfg);
    if (!out || !pcm_is_ready(out)) {
        fprintf(stderr, "[GAGAL] buka C%uD%up (%u kanal): %s\n", card, dev, ch, pcm_get_error(out));
        if (out) pcm_close(out);
        return 1;
    }

    size_t in_bytes  = FRAMES * 2 * sizeof(int16_t);
    size_t out_bytes = (size_t)FRAMES * ch * sizeof(int16_t);
    int16_t *in_buf  = (int16_t *)malloc(in_bytes);
    int16_t *out_buf = (int16_t *)calloc(1, out_bytes);
    if (!in_buf || !out_buf) { fprintf(stderr, "memori habis\n"); return 1; }

    fprintf(stderr, "[ACOR_SINK] stdin -> C%uD%up, %u kanal, %u Hz\n", card, dev, ch, rate);

    int rc = 0;
    while (running) {
        int r = read_full(0, in_buf, in_bytes);
        if (r == 0) break;                 /* sumber menutup pipa: selesai normal */
        if (r < 0) { if (running) rc = 1; break; }
        for (int f = 0; f < FRAMES; f++) {
            int16_t l = in_buf[f * 2], rr = in_buf[f * 2 + 1];
            int16_t *o = out_buf + (size_t)f * ch;
            if (ch == 1) {
                o[0] = (int16_t)(((int)l + (int)rr) / 2);
            } else {
                o[0] = l; o[1] = rr;
                for (unsigned int c = 2; c < ch; c++) o[c] = 0;
            }
        }
        if (pcm_write(out, out_buf, (unsigned int)out_bytes) != 0) {
            fprintf(stderr, "[STOP] tulis ALSA gagal: %s\n", pcm_get_error(out));
            rc = 1;
            break;
        }
    }
    free(in_buf); free(out_buf);
    pcm_close(out);
    fprintf(stderr, "[ACOR_SINK] berhenti\n");
    return rc;
}
