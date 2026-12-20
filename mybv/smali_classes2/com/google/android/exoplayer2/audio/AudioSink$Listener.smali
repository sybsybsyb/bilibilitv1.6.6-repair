.class public interface abstract Lcom/google/android/exoplayer2/audio/AudioSink$Listener;
.super Ljava/lang/Object;
.source "AudioSink.java"


# annotations
.annotation system Ldalvik/annotation/EnclosingClass;
    value = Lcom/google/android/exoplayer2/audio/AudioSink;
.end annotation

.annotation system Ldalvik/annotation/InnerClass;
    accessFlags = 0x609
    name = "Listener"
.end annotation


# virtual methods
.method public onAudioSinkError(Ljava/lang/Exception;)V
    .registers 2

    return-void
.end method

.method public onOffloadBufferEmptying()V
    .registers 1

    return-void
.end method

.method public onOffloadBufferFull()V
    .registers 1

    return-void
.end method

.method public onPositionAdvancing(J)V
    .registers 3

    return-void
.end method

.method public abstract onPositionDiscontinuity()V
.end method

.method public abstract onSkipSilenceEnabledChanged(Z)V
.end method

.method public abstract onUnderrun(IJJ)V
.end method
