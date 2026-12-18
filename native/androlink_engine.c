#include "tinyalsa_min.h"
#include <stdio.h>
#include <stdlib.h>
#include <stdint.h>
#include <string.h>
#include <signal.h>
#include <stdbool.h>

#define CHANNELS 8
#define FRAMES 256

static volatile bool running = true;
// Matriks routing: matrix[out_pin][in_pin] = nilai gain (0.0 = putus, 1.0 = sambung normal)
static float matrix[CHANNELS][CHANNELS];

void handle_sigint(int sig) {
    running = false;
}

// Baca aturan kabel matriks dari file konfigurasi secara live
void load_matrix(const char *path) {
    FILE *f = fopen(path, "r");
    if (!f) return;

    float temp[CHANNELS][CHANNELS] = {0};
    int in_p, out_p;
    float gain;
    while (fscanf(f, "%d %d %f", &in_p, &out_p, &gain) == 3) {
        if (in_p >= 0 && in_p < CHANNELS && out_p >= 0 && out_p < CHANNELS) {
            temp[out_p][in_p] = gain;
        }
    }
    fclose(f);
    memcpy(matrix, temp, sizeof(matrix));
}

int main(int argc, char **argv) {
    setbuf(stdout, NULL);
    const char *cfg_path = (argc > 1) ? argv[1] : "/data/local/tmp/matrix.cfg";
    signal(SIGINT, handle_sigint);

    // Default awal: sambungkan lurus Pin 0->0, 1->1, ... 7->7
    for (int i = 0; i < CHANNELS; i++) matrix[i][i] = 1.0f;

    struct pcm_config cfg = {
        .channels = CHANNELS,
        .rate = 48000,
        .period_size = FRAMES,
        .period_count = 4,
        .format = PCM_FORMAT_S16_LE,
        .start_threshold = 0,
        .stop_threshold = 0,
        .silence_threshold = 0,
        .silence_size = 0,
        .avail_min = 0
    };

    // Buka 8-kanal Input (dari C2D1c) dan 8-kanal Output (ke C2D0p)
    struct pcm *in = pcm_open(2, 1, PCM_IN, &cfg);
    if (!in || !pcm_is_ready(in)) {
        printf("[GAGAL] In C2D1c: %s\n", pcm_get_error(in));
        return 1;
    }

    struct pcm *out = pcm_open(2, 0, PCM_OUT, &cfg);
    if (!out || !pcm_is_ready(out)) {
        printf("[GAGAL] Out C2D0p: %s\n", pcm_get_error(out));
        pcm_close(in);
        return 1;
    }

    unsigned int bytes = FRAMES * CHANNELS * sizeof(int16_t);
    int16_t *in_buf = (int16_t *)malloc(bytes);
    int16_t *out_buf = (int16_t *)malloc(bytes);

    printf("[ANDROLINK ENGINE AKTIF] 8-In / 8-Out Matrix berjalan...\n");

    int loop_cnt = 0;
    while (running) {
        // Muat ulang posisi kabel matriks tiap ~50ms (tiap 10 blok frame)
        if (++loop_cnt >= 10) {
            load_matrix(cfg_path);
            loop_cnt = 0;
        }

        if (pcm_read(in, in_buf, bytes) != 0) {
            printf("[STOP] Error baca stream: %s\n", pcm_get_error(in));
            break;
        }

        // Proses Pemecahan Pin & Pencampuran Matriks (Interleaved 8-ch)
        for (int f = 0; f < FRAMES; f++) {
            int base = f * CHANNELS;
            for (int o = 0; o < CHANNELS; o++) {
                float sum = 0.0f;
                for (int i = 0; i < CHANNELS; i++) {
                    float g = matrix[o][i];
                    if (g != 0.0f) {
                        sum += (float)in_buf[base + i] * g;
                    }
                }
                if (sum > 32767.0f) sum = 32767.0f;
                if (sum < -32768.0f) sum = -32768.0f;
                out_buf[base + o] = (int16_t)sum;
            }
        }

        if (pcm_write(out, out_buf, bytes) != 0) {
            printf("[STOP] Error tulis stream: %s\n", pcm_get_error(out));
            break;
        }
    }

    free(in_buf);
    free(out_buf);
    pcm_close(out);
    pcm_close(in);
    printf("[ANDROLINK ENGINE BERHENTI]\n");
    return 0;
}
