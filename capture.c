// Window-only capture and synchronous low-delay NVENC. The parent supplies the
// authenticated client's loss feedback over stdin. No desktop or input access.
#include <errno.h>
#include <fcntl.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <unistd.h>
#include <libavcodec/avcodec.h>
#include <libavdevice/avdevice.h>
#include <libavformat/avformat.h>
#include <libavutil/opt.h>
#include <libavutil/time.h>
#include <libswscale/swscale.h>

static void check(int result, const char *operation) {
    if (result < 0) {
        fprintf(stderr, "Relay %s: %s\n", operation, av_err2str(result));
        exit(1);
    }
}

static void set_rate(AVCodecContext *enc, int kbps) {
    enc->bit_rate = kbps * 1000;
    enc->rc_max_rate = enc->bit_rate;
    enc->rc_buffer_size = enc->bit_rate / enc->framerate.num;
}

int main(int argc, char **argv) {
    if (argc != 6 || !getenv("DISPLAY") || atoi(argv[1])<=0) return 2;
    int width = atoi(argv[2]), height = atoi(argv[3]), fps = atoi(argv[4]), kbps = atoi(argv[5]);
    if (width<320 || width>3840 || height<180 || height>2160 || fps<15 || fps>120 ||
        kbps<1000 || kbps>50000) return 2;
    av_log_set_level(AV_LOG_ERROR);
    avdevice_register_all();
    AVFormatContext *input = NULL;
    const AVCodec *nvenc=avcodec_find_encoder_by_name("h264_nvenc");
    if (!nvenc) return 1;
    AVCodecContext *enc=avcodec_alloc_context3(nvenc);
    if (!enc) return 1;
    enc->width=width;
    enc->height=height;
    enc->time_base=(AVRational){1,fps};
    enc->framerate=(AVRational){fps,1};
    enc->pix_fmt=AV_PIX_FMT_NV12;
    enc->color_primaries=AVCOL_PRI_BT709;
    enc->color_trc=AVCOL_TRC_BT709;
    enc->colorspace=AVCOL_SPC_BT709;
    enc->color_range=AVCOL_RANGE_MPEG;
    enc->max_b_frames=0;
    enc->refs=1;
    enc->gop_size=fps*3;
    enc->flags |= AV_CODEC_FLAG_LOW_DELAY;
    set_rate(enc,kbps);
    const char *params[][2] = {{"preset","p4"},{"tune","ull"},{"profile","high"},
        {"rc","cbr"},{"rc-lookahead","0"},{"zerolatency","1"},{"delay","0"},
        {"surfaces","4"},{"dpb_size","1"},{"forced-idr","1"},{"multipass","disabled"}};
    for (unsigned i=0;i<sizeof(params)/sizeof(params[0]);i++)
        check(av_opt_set(enc->priv_data,params[i][0],params[i][1],0),params[i][0]);
    check(avcodec_open2(enc,nvenc,NULL),"open NVENC");
    // Starting the grabber before NVENC initialization makes its frame
    // scheduler try to catch up by emitting a burst of stale timestamps.
    AVDictionary *opts = NULL;
    av_dict_set(&opts,"window_id",argv[1],0);
    av_dict_set(&opts,"draw_mouse","0",0);
    av_dict_set(&opts,"framerate",argv[4],0);
    const AVInputFormat *x11 = av_find_input_format("x11grab");
    if (!x11) return 1;
    check(avformat_open_input(&input,getenv("DISPLAY"),x11,&opts),"open game window");
    if (av_dict_count(opts) || input->nb_streams!=1) return 1;
    AVCodecParameters *src = input->streams[0]->codecpar;
    if (src->format!=AV_PIX_FMT_BGR0 && src->format!=AV_PIX_FMT_BGRA) return 1;
#if LIBSWSCALE_VERSION_MAJOR >= 9
    struct SwsContext *scale=sws_alloc_context();
    if (!scale) return 1;
    scale->threads=4;
    scale->flags=SWS_BILINEAR;
#else
    struct SwsContext *scale=sws_getContext(src->width,src->height,src->format,
        width,height,enc->pix_fmt,SWS_BILINEAR,NULL,NULL,NULL);
    if (!scale) return 1;
    const int *matrix=sws_getCoefficients(SWS_CS_ITU709);
    check(sws_setColorspaceDetails(scale,matrix,1,matrix,0,0,1<<16,1<<16),"BT.709 conversion");
#endif
    AVFrame *rgb=av_frame_alloc();
    if (!rgb) return 1;
    rgb->format=src->format;
    rgb->width=src->width; rgb->height=src->height;
    rgb->colorspace=AVCOL_SPC_RGB;
    rgb->color_range=AVCOL_RANGE_JPEG;
    rgb->color_primaries=AVCOL_PRI_BT709;
    rgb->color_trc=AVCOL_TRC_BT709;
    AVFrame *frame=av_frame_alloc();
    AVPacket *raw=av_packet_alloc(), *video=av_packet_alloc();
    if (!frame||!raw||!video) return 1;
    frame->format=enc->pix_fmt; frame->width=width; frame->height=height;
    frame->colorspace=enc->colorspace;
    frame->color_range=enc->color_range;
    frame->color_primaries=enc->color_primaries;
    frame->color_trc=enc->color_trc;
    check(av_frame_get_buffer(frame,32),"allocate frame");
    fcntl(STDIN_FILENO,F_SETFL,O_NONBLOCK);
    int64_t stamps[32]={0};
    for (int64_t n=0;;n++) {
        check(av_read_frame(input,raw),"capture");
        if (raw->size < src->height*src->width*4) return 1;
        stamps[n%32]=av_rescale_q(raw->pts,input->streams[0]->time_base,AV_TIME_BASE_Q);
        check(av_packet_make_refcounted(raw),"window buffer");
        rgb->buf[0]=av_buffer_ref(raw->buf);
        if (!rgb->buf[0]) return 1;
        rgb->data[0]=raw->data;
        rgb->linesize[0]=raw->size/src->height;
        check(av_frame_make_writable(frame),"reuse frame");
        check(sws_scale_frame(scale,frame,rgb),"convert");
        av_buffer_unref(&rgb->buf[0]);
        rgb->data[0]=NULL;
        av_packet_unref(raw);
        frame->pts=n;
        frame->pict_type=AV_PICTURE_TYPE_NONE;
        unsigned char cmd[32];
        ssize_t len=read(STDIN_FILENO,cmd,sizeof(cmd));
        if (!len) break;
        for(ssize_t i=0;i<len;i++){
            if (cmd[i]==0) frame->pict_type=AV_PICTURE_TYPE_I;
            else if (cmd[i]>=40 && cmd[i]<=100) set_rate(enc,kbps*cmd[i]/100);
        }
        check(avcodec_send_frame(enc,frame),"send");
        for (;;) {
            int rc=avcodec_receive_packet(enc,video);
            if (rc==AVERROR(EAGAIN)) break;
            check(rc,"receive");
            if(video->pts<0 || video->size<1) return 1;
            int64_t stamp=stamps[video->pts%32];
            printf("%ld %d\n",(long)stamp,video->size);
            if (fwrite(video->data,1,video->size,stdout)!=(size_t)video->size || fflush(stdout)) return 1;
            av_packet_unref(video);
        }
    }
    sws_freeContext(scale);av_frame_free(&rgb);
    av_frame_free(&frame); av_packet_free(&raw); av_packet_free(&video);
    avcodec_free_context(&enc); avformat_close_input(&input);
    return 0;
}
