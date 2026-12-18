#include "tinyalsa_min.h"
#include <stdio.h>
#include <stdlib.h>
#include <unistd.h>
#include <signal.h>
#include <stdbool.h>

static volatile bool running = true;

void handle_sigint(int sig) {
    running = false;
}

int main(int argc, char **argv) {
    setbuf(stdout, NULL); unsigned int card = (argc > 1) ? atoi(argv[1]) : 0;
    signal(SIGINT, handle_sigint);

    struct mixer *m = mixer_open(card);
    if (!m) {
        printf("Gagal membuka mixer Card %u\n", card);
        return 1;
    }

    unsigned int num_ctls = mixer_get_num_ctls(m);
    printf("=== MONITOR SAKELAR REAL-TIME: Card %u (%s) | Total: %u Sakelar ===\n",
           card, mixer_get_name(m), num_ctls);
    printf("Menampilkan semua sakelar yang AKTIF saat ini:\n\n");

    int *last_val = (int *)calloc(num_ctls, sizeof(int));

    // 1. Tampilkan kondisi awal semua sakelar yang sedang ON / tidak 0
    for (unsigned int i = 0; i < num_ctls; i++) {
        struct mixer_ctl *ctl = mixer_get_ctl(m, i);
        enum mixer_ctl_type type = mixer_ctl_get_type(ctl);
        int val = mixer_ctl_get_value(ctl, 0);
        last_val[i] = val;

        if (type == MIXER_CTL_TYPE_ENUM) {
            const char *str = mixer_ctl_get_enum_string(ctl, val);
            if (val > 0) {
                printf("[%3u] %-42s = %s (%d)\n", i, mixer_ctl_get_name(ctl), str ? str : "?", val);
            }
        } else if (type == MIXER_CTL_TYPE_BOOL || type == MIXER_CTL_TYPE_INT) {
            if (val > 0) {
                printf("[%3u] %-42s = %d\n", i, mixer_ctl_get_name(ctl), val);
            }
        }
    }

    printf("\n--- MEMANTAU PERUBAHAN REAL-TIME (Coba putar lagu/mic, Ctrl+C untuk stop) ---\n");

    // 2. Pantau perubahan secara real-time tiap 100ms
    while (running) {
        for (unsigned int i = 0; i < num_ctls; i++) {
            struct mixer_ctl *ctl = mixer_get_ctl(m, i);
            enum mixer_ctl_type type = mixer_ctl_get_type(ctl);
            if (type == MIXER_CTL_TYPE_BYTE || type == MIXER_CTL_TYPE_UNKNOWN) continue;

            int val = mixer_ctl_get_value(ctl, 0);
            if (val != last_val[i]) {
                if (type == MIXER_CTL_TYPE_ENUM) {
                    const char *str = mixer_ctl_get_enum_string(ctl, val);
                    printf("[UBAH] [%3u] %-38s -> %s (%d)\n", i, mixer_ctl_get_name(ctl), str ? str : "?", val);
                } else {
                    printf("[UBAH] [%3u] %-38s -> %d (sebelumnya %d)\n", i, mixer_ctl_get_name(ctl), val, last_val[i]);
                }
                fflush(stdout);
                last_val[i] = val;
            }
        }
        usleep(100000); // Cek tiap 0.1 detik
    }

    free(last_val);
    mixer_close(m);
    printf("\nMonitor berhenti.\n");
    return 0;
}
