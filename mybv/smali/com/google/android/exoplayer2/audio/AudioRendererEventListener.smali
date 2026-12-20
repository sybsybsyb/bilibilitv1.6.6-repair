.class public interface abstract Lcom/google/android/exoplayer2/audio/AudioRendererEventListener;
.super Ljava/lang/Object;
.source "AudioRendererEventListener.java"


# annotations
.annotation system Ldalvik/annotation/MemberClasses;
    value = {
        Lcom/google/android/exoplayer2/audio/AudioRendererEventListener$EventDispatcher;
    }
.end annotation


# virtual methods
.method public onAudioCodecError(Ljava/lang/Exception;)V
    .registers 2

    return-void
.end method

.method public onAudioDecoderInitialized(Ljava/lang/String;JJ)V
    .registers 6

    return-void
.end method

.method public onAudioDecoderReleased(Ljava/lang/String;)V
    .registers 2

    return-void
.end method

.method public onAudioDisabled(Lcom/google/android/exoplayer2/decoder/DecoderCounters;)V
    .registers 2

    return-void
.end method

.method public onAudioEnabled(Lcom/google/android/exoplayer2/decoder/DecoderCounters;)V
    .registers 2

    return-void
.end method

.method public onAudioInputFormatChanged(Lcom/google/android/exoplayer2/Format;)V
    .registers 2
    .annotation runtime Ljava/lang/Deprecated;
    .end annotation

    return-void
.end method

.method public onAudioInputFormatChanged(Lcom/google/android/exoplayer2/Format;Lcom/google/android/exoplayer2/decoder/DecoderReuseEvaluation;)V
    .registers 3

    return-void
.end method

.method public onAudioPositionAdvancing(J)V
    .registers 3

    return-void
.end method

.method public onAudioSinkError(Ljava/lang/Exception;)V
    .registers 2

    return-void
.end method

.method public onAudioUnderrun(IJJ)V
    .registers 6

    return-void
.end method

.method public onSkipSilenceEnabledChanged(Z)V
    .registers 2

    return-void
.end method
