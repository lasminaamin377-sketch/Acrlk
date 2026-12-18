#include "tinyalsa_min.h"
#include <stdio.h>
#include <stdlib.h>
#include <signal.h>
#include <stdbool.h>

static volatile bool running = true;

void handle_sigint(int sig) {
    running = false;
}

int main(int argc, char **argv) {
    if (argc < 5) {
        printf("Cara pakai: %s <in_card> <in_dev> <out_card> <out_dev>\n", argv[0]);
        return 1;
    }

    unsigned int in_card  = atoi(argv[1]);
    unsigned int in_dev   = atoi(argv[2]);
    unsigned int out_card = atoi(argv[3]);
    unsigned int out_dev  = atoi(argv[4]);

    signal(SIGINT, handle_sigint);

    struct pcm_config config = {
        .channels = 2,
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

    struct pcm *pcm_in = pcm_open(in_card, in_dev, PCM_IN, &config);
    if (!pcm_in || !pcm_is_ready(pcm_in)) {
        printf("Gagal buka INPUT C%uD%uc: %s\n", in_card, in_dev, pcm_get_error(pcm_in));
        return 1;
    }

    struct pcm *pcm_out = pcm_open(out_card, out_dev, PCM_OUT, &config);
    if (!pcm_out || !pcm_is_ready(pcm_out)) {
        printf("Gagal buka OUTPUT C%uD%up: %s\n", out_card, out_dev, pcm_get_error(pcm_out));
        pcm_close(pcm_in);
        return 1;
    }

    unsigned int buf_size = pcm_frames_to_bytes(pcm_in, pcm_get_buffer_size(pcm_in));
    char *buffer = (char *)malloc(buf_size);

    printf("ROUTING AKTIF: C%uD%uc ---> C%uD%up\n", in_card, in_dev, out_card, out_dev);

    while (running) {
        if (pcm_read(pcm_in, buffer, buf_size) != 0) {
            printf("Stop: Gagal baca INPUT (%s)\n", pcm_get_error(pcm_in));
            break;
        }
        if (pcm_write(pcm_out, buffer, buf_size) != 0) {
            printf("Stop: Gagal tulis OUTPUT (%s)\n", pcm_get_error(pcm_out));
            break;
        }
    }

    free(buffer);
    pcm_close(pcm_out);
    pcm_close(pcm_in);
    printf("Selesai dengan aman.\n");
    return 0;
}
