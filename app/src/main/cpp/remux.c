// Lossless remux (stream copy) of any input FFmpeg can read into Matroska.
#include <jni.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include <android/log.h>
#include <libavformat/avformat.h>
#include <libavutil/dict.h>
#include <libavutil/error.h>
#include <libavutil/log.h>

#define TAG "HarkRemux"
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

static int loaded = 0;
static char load_error[64] = "";
static int load(void) { if (!loaded) { avformat_network_init(); loaded = 1; } return 0; }

typedef struct { volatile int cancel; } Ctx;

static int interrupt_cb(void *opaque) { return ((Ctx *) opaque)->cancel; }

static double now_s(void) { struct timespec t; clock_gettime(CLOCK_MONOTONIC, &t); return t.tv_sec + t.tv_nsec / 1e9; }

static jstring err_str(JNIEnv *env, const char *what, int code) {
    char buf[160], msg[256];
    av_strerror(code, buf, sizeof buf);
    snprintf(msg, sizeof msg, "%s: %s", what, buf);
    return (*env)->NewStringUTF(env, msg);
}

__attribute__((visibility("default"))) JNIEXPORT jlong JNICALL Java_com_muselee_harkplayer_download_Remuxer_nativeCreate(JNIEnv *env, jclass cls) {
    return (jlong) (intptr_t) calloc(1, sizeof(Ctx));
}

__attribute__((visibility("default"))) JNIEXPORT void JNICALL Java_com_muselee_harkplayer_download_Remuxer_nativeCancel(JNIEnv *env, jclass cls, jlong h) {
    if (h) ((Ctx *) (intptr_t) h)->cancel = 1;
}

__attribute__((visibility("default"))) JNIEXPORT void JNICALL Java_com_muselee_harkplayer_download_Remuxer_nativeFree(JNIEnv *env, jclass cls, jlong h) {
    free((void *) (intptr_t) h);
}

/**
 * Returns null on success or an error message. headers: "Key: value\r\n..." for network inputs.
 * progress.onProgress(posUs, durationUs) is called about every 500 ms.
 */
__attribute__((visibility("default"))) JNIEXPORT jstring JNICALL Java_com_muselee_harkplayer_download_Remuxer_nativeRemux(
        JNIEnv *env, jclass cls, jlong h, jstring jin, jstring jheaders, jstring jout, jobject progress) {
    if (load() < 0) return (*env)->NewStringUTF(env, load_error);
    Ctx *ctx = (Ctx *) (intptr_t) h;
    const char *in = (*env)->GetStringUTFChars(env, jin, NULL);
    const char *out = (*env)->GetStringUTFChars(env, jout, NULL);
    const char *headers = jheaders ? (*env)->GetStringUTFChars(env, jheaders, NULL) : NULL;
    jmethodID onProgress = (*env)->GetMethodID(env, (*env)->GetObjectClass(env, progress), "onProgress", "(JJ)V");

    AVFormatContext *ic = NULL, *oc = NULL;
    AVPacket *pkt = NULL;
    AVDictionary *opts = NULL;
    int *map = NULL;
    jstring result = NULL;
    int ret;

    // Input
    av_dict_set(&opts, "reconnect", "1", 0);
    av_dict_set(&opts, "rw_timeout", "30000000", 0);
    av_dict_set(&opts, "allowed_extensions", "ALL", 0);
    av_dict_set(&opts, "protocol_whitelist", "file,http,https,tcp,tls,crypto,data,hls", 0);
    if (headers && headers[0]) av_dict_set(&opts, "headers", headers, 0);
    AVIOInterruptCB icb = { interrupt_cb, ctx };
    AVFormatContext *tmp = NULL;
    tmp = avformat_alloc_context();
    tmp->interrupt_callback = icb;
    if ((ret = avformat_open_input(&tmp, in, NULL, &opts)) < 0) { result = err_str(env, "打开输入失败", ret); goto end; }
    ic = tmp;
    ic->interrupt_callback = icb;
    if ((ret = avformat_find_stream_info(ic, NULL)) < 0) { result = err_str(env, "读取流信息失败", ret); goto end; }

    // Output
    if ((ret = avformat_alloc_output_context2(&oc, NULL, "matroska", out)) < 0 || !oc) { result = err_str(env, "创建输出失败", ret); goto end; }
    map = calloc(ic->nb_streams, sizeof(int));
    int n = 0;
    for (unsigned i = 0; i < ic->nb_streams; i++) {
        AVCodecParameters *par = ic->streams[i]->codecpar;
        enum AVMediaType t = par->codec_type;
        map[i] = -1;
        if (t != AVMEDIA_TYPE_VIDEO && t != AVMEDIA_TYPE_AUDIO && t != AVMEDIA_TYPE_SUBTITLE && t != AVMEDIA_TYPE_ATTACHMENT) continue;
        if (t != AVMEDIA_TYPE_ATTACHMENT && avformat_query_codec(oc->oformat, par->codec_id, FF_COMPLIANCE_NORMAL) != 1) continue;
        AVStream *os = avformat_new_stream(oc, NULL);
        if (!os || avcodec_parameters_copy(os->codecpar, par) < 0) { result = (*env)->NewStringUTF(env, "复制流参数失败"); goto end; }
        os->codecpar->codec_tag = 0;
        os->time_base = ic->streams[i]->time_base;
        os->disposition = ic->streams[i]->disposition;
        av_dict_copy(&os->metadata, ic->streams[i]->metadata, 0);
        map[i] = n++;
    }
    if (n == 0) { result = (*env)->NewStringUTF(env, "没有可封装的音视频流"); goto end; }
    av_dict_copy(&oc->metadata, ic->metadata, 0);
    oc->interrupt_callback = icb;
    if ((ret = avio_open2(&oc->pb, out, AVIO_FLAG_WRITE, &oc->interrupt_callback, NULL)) < 0) { result = err_str(env, "写文件失败", ret); goto end; }
    if ((ret = avformat_write_header(oc, NULL)) < 0) { result = err_str(env, "写文件头失败", ret); goto end; }

    pkt = av_packet_alloc();
    jlong duration = ic->duration > 0 ? ic->duration : 0;
    double last = 0;
    for (;;) {
        if (ctx->cancel) { result = (*env)->NewStringUTF(env, "已取消"); goto end; }
        ret = av_read_frame(ic, pkt);
        if (ret == AVERROR_EOF) break;
        if (ret < 0) { result = err_str(env, "读取失败", ret); goto end; }
        int si = pkt->stream_index;
        if (si >= (int) ic->nb_streams || map[si] < 0) { av_packet_unref(pkt); continue; }
        AVStream *ist = ic->streams[si], *ost = oc->streams[map[si]];
        int64_t posUs = pkt->pts != AV_NOPTS_VALUE ? (int64_t) (pkt->pts * av_q2d(ist->time_base) * 1e6) : -1;
        pkt->stream_index = map[si];
        av_packet_rescale_ts(pkt, ist->time_base, ost->time_base);
        pkt->pos = -1;
        if ((ret = av_interleaved_write_frame(oc, pkt)) < 0) { result = err_str(env, "写入失败", ret); goto end; }
        double t = now_s();
        if (t - last > 0.5 && posUs >= 0) {
            last = t;
            (*env)->CallVoidMethod(env, progress, onProgress, (jlong) posUs, duration);
            if ((*env)->ExceptionCheck(env)) { (*env)->ExceptionClear(env); ctx->cancel = 1; }
        }
    }
    if ((ret = av_write_trailer(oc)) < 0) { result = err_str(env, "写文件尾失败", ret); goto end; }

end:
    if (pkt) av_packet_free(&pkt);
    if (opts) av_dict_free(&opts);
    if (ic) avformat_close_input(&ic);
    if (oc) { if (oc->pb) avio_closep(&oc->pb); avformat_free_context(oc); }
    free(map);
    (*env)->ReleaseStringUTFChars(env, jin, in);
    (*env)->ReleaseStringUTFChars(env, jout, out);
    if (headers) (*env)->ReleaseStringUTFChars(env, jheaders, headers);
    return result;
}
