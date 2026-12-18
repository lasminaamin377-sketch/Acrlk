#include "tinyalsa_min.h"
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
struct pcm { FILE *f; unsigned int ch; int in; };
struct pcm *pcm_open(unsigned int card, unsigned int dev, unsigned int flags, const struct pcm_config *c) {
    struct pcm *p = calloc(1, sizeof *p); p->ch = c->channels; p->in = (flags & PCM_IN) != 0;
    const char *path = p->in ? getenv("STUB_IN") : getenv("STUB_OUT");
    p->f = fopen(path, p->in ? "rb" : "wb"); if (!p->f) { free(p); return NULL; } return p; }
int pcm_close(struct pcm *p) { if (p) { fclose(p->f); free(p);} return 0; }
int pcm_is_ready(const struct pcm *p) { return p != NULL; }
unsigned int pcm_get_buffer_size(const struct pcm *p){return 1024;}
unsigned int pcm_frames_to_bytes(const struct pcm *p, unsigned int f){return f*p->ch*2;}
int pcm_read(struct pcm *p, void *d, unsigned int n) { return fread(d,1,n,p->f)==n ? 0 : -1; }
int pcm_write(struct pcm *p, const void *d, unsigned int n) { return fwrite(d,1,n,p->f)==n ? 0 : -1; }
const char *pcm_get_error(const struct pcm *p) { return "stub"; }
struct mixer *mixer_open(unsigned int c){return 0;} void mixer_close(struct mixer *m){}
const char *mixer_get_name(const struct mixer *m){return "";} unsigned int mixer_get_num_ctls(const struct mixer *m){return 0;}
struct mixer_ctl *mixer_get_ctl(struct mixer *m, unsigned int i){return 0;}
const char *mixer_ctl_get_name(const struct mixer_ctl *c){return "";}
enum mixer_ctl_type mixer_ctl_get_type(const struct mixer_ctl *c){return MIXER_CTL_TYPE_UNKNOWN;}
unsigned int mixer_ctl_get_num_values(const struct mixer_ctl *c){return 0;}
int mixer_ctl_get_value(const struct mixer_ctl *c, unsigned int i){return 0;}
const char *mixer_ctl_get_enum_string(struct mixer_ctl *c, unsigned int e){return "";}
int mixer_ctl_set_value(struct mixer_ctl *c, unsigned int i, int v){return 0;}
int mixer_ctl_set_enum_by_string(struct mixer_ctl *c, const char *s){return 0;}
