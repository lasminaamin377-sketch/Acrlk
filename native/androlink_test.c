#include "tinyalsa_min.h"
#include <stdio.h>

int main() {
    setbuf(stdout, NULL);
    struct pcm_config cfg8 = {
        .channels = 8,
        .rate = 48000,
        .period_size = 256,
        .period_count = 4,
        .format = PCM_FORMAT_S16_LE,
        .start_threshold = 0,
        .stop_threshold = 0,
        .silence_threshold = 0,
        .silence_size = 0,
        .avail_min = 0
    };

    printf("=== UJI JALUR 8-KANAL ANDROLINK (CARD 2) ===\n");

    struct pcm *out = pcm_open(2, 0, PCM_OUT, &cfg8);
    if (!out || !pcm_is_ready(out)) {
        printf("[GAGAL] C2D0p (8-ch Out): %s\n", pcm_get_error(out));
    } else {
        printf("[OK] C2D0p (8-ch Out) SIAP! Buffer: %u frames\n", pcm_get_buffer_size(out));
        pcm_close(out);
    }

    struct pcm *in = pcm_open(2, 1, PCM_IN, &cfg8);
    if (!in || !pcm_is_ready(in)) {
        printf("[GAGAL] C2D1c (8-ch In) : %s\n", pcm_get_error(in));
    } else {
        printf("[OK] C2D1c (8-ch In)  SIAP! Buffer: %u frames\n", pcm_get_buffer_size(in));
        pcm_close(in);
    }

    return 0;
}
