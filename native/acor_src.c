/* acor_src: baca kartu ALSA (tinyalsa) -> tulis PCM stereo S16LE ke stdout.
 * Dipakai ACOR Pipeline sebagai sumber "ALSA (root)".
 * Pakai: acor_src <card> <dev> [kanal=2] [rate=48000]
 * Kanal > 2: hanya kanal 0 (L) dan 1 (R) yang diteruskan.
 * Kanal = 1: mono digandakan ke L dan R. */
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

static int write_full(int fd, const void *src, size_t n) {
    size_t sent = 0;
    while (sent < n) {
        ssize_t w = write(fd, (const char *)src + sent, n - sent);
        if (w > 0) { sent += (size_t)w; continue; }
        if (w < 0 && errno == EINTR) { if (!running) return -1; continue; }
        return -1;
    }
    return 0;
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
    sa.sa_handler = on_sig;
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
    struct pcm *in = pcm_open(card, dev, PCM_IN, &cfg);
    if (!in || !pcm_is_ready(in)) {
        fprintf(stderr, "[GAGAL] buka C%uD%uc (%u kanal): %s\n", card, dev, ch, pcm_get_error(in));
        if (in) pcm_close(in);
        return 1;
    }

    size_t in_bytes  = (size_t)FRAMES * ch * sizeof(int16_t);
    size_t out_bytes = FRAMES * 2 * sizeof(int16_t);
    int16_t *in_buf  = (int16_t *)malloc(in_bytes);
    int16_t *out_buf = (int16_t *)malloc(out_bytes);
    if (!in_buf || !out_buf) { fprintf(stderr, "memori habis\n"); return 1; }

    fprintf(stderr, "[ACOR_SRC] C%uD%uc, %u kanal, %u Hz -> stdout\n", card, dev, ch, rate);

    int rc = 0;
    while (running) {
        if (pcm_read(in, in_buf, (unsigned int)in_bytes) != 0) {
            if (running) { fprintf(stderr, "[STOP] baca ALSA gagal: %s\n", pcm_get_error(in)); rc = 1; }
            break;
        }
        for (int f = 0; f < FRAMES; f++) {
            const int16_t *i = in_buf + (size_t)f * ch;
            out_buf[f * 2]     = i[0];
            out_buf[f * 2 + 1] = (ch == 1) ? i[0] : i[1];
        }
        if (write_full(1, out_buf, out_bytes) != 0) break;   /* penerima menutup pipa */
    }
    free(in_buf); free(out_buf);
    pcm_close(in);
    fprintf(stderr, "[ACOR_SRC] berhenti\n");
    return rc;
}
