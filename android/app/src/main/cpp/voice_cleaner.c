/* Noise around the speaker is taken out of the microphone sound with RNNoise (BSD, see rnnoise/).
 * A little of the untouched sound stays in, so long madd and ghunnah are not swallowed. */
#include <stdlib.h>
#include <string.h>
#include "rnnoise.h"

#define FRAME 480 /* 10 ms at 48 kHz, the only size RNNoise knows */
#define DRY 0.05f

typedef struct { DenoiseState *st; float last[FRAME]; } Cleaner;

Cleaner *cleaner_new(void) {
    Cleaner *c = calloc(1, sizeof(Cleaner));
    if (c && !(c->st = rnnoise_create(NULL))) { free(c); c = NULL; }
    return c;
}

void cleaner_free(Cleaner *c) { if (c) { rnnoise_destroy(c->st); free(c); } }

/* RNNoise answers one frame later, so the untouched part comes from the frame before. */
void cleaner_run(Cleaner *c, float *x) {
    float in[FRAME], out[FRAME];
    memcpy(in, x, sizeof in);
    rnnoise_process_frame(c->st, out, in);
    for (int i = 0; i < FRAME; i++) x[i] = (1 - DRY) * out[i] + DRY * c->last[i];
    memcpy(c->last, in, sizeof in);
}

#ifdef __ANDROID__
#include <jni.h>

JNIEXPORT jlong JNICALL Java_com_tqii_liveclass_VoiceCleaner_open(JNIEnv *e, jobject o) { return (jlong) (intptr_t) cleaner_new(); }

JNIEXPORT void JNICALL Java_com_tqii_liveclass_VoiceCleaner_close(JNIEnv *e, jobject o, jlong p) { cleaner_free((Cleaner *) (intptr_t) p); }

JNIEXPORT void JNICALL Java_com_tqii_liveclass_VoiceCleaner_run(JNIEnv *e, jobject o, jlong p, jobject buf) {
    float *x = (*e)->GetDirectBufferAddress(e, buf);
    if (p && x && (*e)->GetDirectBufferCapacity(e, buf) >= (jlong) (FRAME * sizeof(float))) cleaner_run((Cleaner *) (intptr_t) p, x);
}
#endif
