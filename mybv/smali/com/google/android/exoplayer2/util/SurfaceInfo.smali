.class public final Lcom/google/android/exoplayer2/util/SurfaceInfo;
.super Ljava/lang/Object;
.source "SurfaceInfo.java"


# instance fields
.field public final height:I

.field public final orientationDegrees:I

.field public final surface:Landroid/view/Surface;

.field public final width:I


# direct methods
.method public constructor <init>(Landroid/view/Surface;II)V
    .registers 5

    const/4 v0, 0x0

    .line 41
    invoke-direct {p0, p1, p2, p3, v0}, Lcom/google/android/exoplayer2/util/SurfaceInfo;-><init>(Landroid/view/Surface;III)V

    return-void
.end method

.method public constructor <init>(Landroid/view/Surface;III)V
    .registers 7

    .line 45
    invoke-direct {p0}, Ljava/lang/Object;-><init>()V

    if-eqz p4, :cond_14

    const/16 v0, 0x5a

    if-eq p4, v0, :cond_14

    const/16 v0, 0xb4

    if-eq p4, v0, :cond_14

    const/16 v0, 0x10e

    if-ne p4, v0, :cond_12

    goto :goto_14

    :cond_12
    const/4 v0, 0x0

    goto :goto_15

    :cond_14
    :goto_14
    const/4 v0, 0x1

    .line 46
    :goto_15
    const-string v1, "orientationDegrees must be 0, 90, 180, or 270"

    invoke-static {v0, v1}, Lcom/google/android/exoplayer2/util/Assertions;->checkArgument(ZLjava/lang/Object;)V

    .line 52
    iput-object p1, p0, Lcom/google/android/exoplayer2/util/SurfaceInfo;->surface:Landroid/view/Surface;

    .line 53
    iput p2, p0, Lcom/google/android/exoplayer2/util/SurfaceInfo;->width:I

    .line 54
    iput p3, p0, Lcom/google/android/exoplayer2/util/SurfaceInfo;->height:I

    .line 55
    iput p4, p0, Lcom/google/android/exoplayer2/util/SurfaceInfo;->orientationDegrees:I

    return-void
.end method


# virtual methods
.method public equals(Ljava/lang/Object;)Z
    .registers 6

    const/4 v0, 0x1

    if-ne p0, p1, :cond_4

    return v0

    .line 63
    :cond_4
    instance-of v1, p1, Lcom/google/android/exoplayer2/util/SurfaceInfo;

    const/4 v2, 0x0

    if-nez v1, :cond_a

    return v2

    .line 66
    :cond_a
    check-cast p1, Lcom/google/android/exoplayer2/util/SurfaceInfo;

    .line 67
    iget v1, p0, Lcom/google/android/exoplayer2/util/SurfaceInfo;->width:I

    iget v3, p1, Lcom/google/android/exoplayer2/util/SurfaceInfo;->width:I

    if-ne v1, v3, :cond_29

    iget v1, p0, Lcom/google/android/exoplayer2/util/SurfaceInfo;->height:I

    iget v3, p1, Lcom/google/android/exoplayer2/util/SurfaceInfo;->height:I

    if-ne v1, v3, :cond_29

    iget v1, p0, Lcom/google/android/exoplayer2/util/SurfaceInfo;->orientationDegrees:I

    iget v3, p1, Lcom/google/android/exoplayer2/util/SurfaceInfo;->orientationDegrees:I

    if-ne v1, v3, :cond_29

    iget-object v1, p0, Lcom/google/android/exoplayer2/util/SurfaceInfo;->surface:Landroid/view/Surface;

    iget-object p1, p1, Lcom/google/android/exoplayer2/util/SurfaceInfo;->surface:Landroid/view/Surface;

    .line 70
    invoke-virtual {v1, p1}, Ljava/lang/Object;->equals(Ljava/lang/Object;)Z

    move-result p1

    if-eqz p1, :cond_29

    goto :goto_2a

    :cond_29
    move v0, v2

    :goto_2a
    return v0
.end method

.method public hashCode()I
    .registers 3

    .line 75
    iget-object v0, p0, Lcom/google/android/exoplayer2/util/SurfaceInfo;->surface:Landroid/view/Surface;

    invoke-virtual {v0}, Ljava/lang/Object;->hashCode()I

    move-result v0

    mul-int/lit8 v0, v0, 0x1f

    .line 76
    iget v1, p0, Lcom/google/android/exoplayer2/util/SurfaceInfo;->width:I

    add-int/2addr v0, v1

    mul-int/lit8 v0, v0, 0x1f

    .line 77
    iget v1, p0, Lcom/google/android/exoplayer2/util/SurfaceInfo;->height:I

    add-int/2addr v0, v1

    mul-int/lit8 v0, v0, 0x1f

    .line 78
    iget v1, p0, Lcom/google/android/exoplayer2/util/SurfaceInfo;->orientationDegrees:I

    add-int/2addr v0, v1

    return v0
.end method
