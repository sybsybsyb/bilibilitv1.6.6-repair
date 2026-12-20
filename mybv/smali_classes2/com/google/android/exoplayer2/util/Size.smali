.class public final Lcom/google/android/exoplayer2/util/Size;
.super Ljava/lang/Object;
.source "Size.java"


# static fields
.field public static final UNKNOWN:Lcom/google/android/exoplayer2/util/Size;

.field public static final ZERO:Lcom/google/android/exoplayer2/util/Size;


# instance fields
.field private final height:I

.field private final width:I


# direct methods
.method static constructor <clinit>()V
    .registers 2

    .line 28
    new-instance v0, Lcom/google/android/exoplayer2/util/Size;

    const/4 v1, -0x1

    invoke-direct {v0, v1, v1}, Lcom/google/android/exoplayer2/util/Size;-><init>(II)V

    sput-object v0, Lcom/google/android/exoplayer2/util/Size;->UNKNOWN:Lcom/google/android/exoplayer2/util/Size;

    .line 32
    new-instance v0, Lcom/google/android/exoplayer2/util/Size;

    const/4 v1, 0x0

    invoke-direct {v0, v1, v1}, Lcom/google/android/exoplayer2/util/Size;-><init>(II)V

    sput-object v0, Lcom/google/android/exoplayer2/util/Size;->ZERO:Lcom/google/android/exoplayer2/util/Size;

    return-void
.end method

.method public constructor <init>(II)V
    .registers 4

    .line 44
    invoke-direct {p0}, Ljava/lang/Object;-><init>()V

    const/4 v0, -0x1

    if-eq p1, v0, :cond_8

    if-ltz p1, :cond_d

    :cond_8
    if-eq p2, v0, :cond_f

    if-ltz p2, :cond_d

    goto :goto_f

    :cond_d
    const/4 v0, 0x0

    goto :goto_10

    :cond_f
    :goto_f
    const/4 v0, 0x1

    .line 45
    :goto_10
    invoke-static {v0}, Lcom/google/android/exoplayer2/util/Assertions;->checkArgument(Z)V

    .line 48
    iput p1, p0, Lcom/google/android/exoplayer2/util/Size;->width:I

    .line 49
    iput p2, p0, Lcom/google/android/exoplayer2/util/Size;->height:I

    return-void
.end method


# virtual methods
.method public equals(Ljava/lang/Object;)Z
    .registers 6

    const/4 v0, 0x0

    if-nez p1, :cond_4

    return v0

    :cond_4
    const/4 v1, 0x1

    if-ne p0, p1, :cond_8

    return v1

    .line 70
    :cond_8
    instance-of v2, p1, Lcom/google/android/exoplayer2/util/Size;

    if-eqz v2, :cond_1b

    .line 71
    check-cast p1, Lcom/google/android/exoplayer2/util/Size;

    .line 72
    iget v2, p0, Lcom/google/android/exoplayer2/util/Size;->width:I

    iget v3, p1, Lcom/google/android/exoplayer2/util/Size;->width:I

    if-ne v2, v3, :cond_1b

    iget v2, p0, Lcom/google/android/exoplayer2/util/Size;->height:I

    iget p1, p1, Lcom/google/android/exoplayer2/util/Size;->height:I

    if-ne v2, p1, :cond_1b

    move v0, v1

    :cond_1b
    return v0
.end method

.method public getHeight()I
    .registers 2

    .line 59
    iget v0, p0, Lcom/google/android/exoplayer2/util/Size;->height:I

    return v0
.end method

.method public getWidth()I
    .registers 2

    .line 54
    iget v0, p0, Lcom/google/android/exoplayer2/util/Size;->width:I

    return v0
.end method

.method public hashCode()I
    .registers 4

    .line 85
    iget v0, p0, Lcom/google/android/exoplayer2/util/Size;->height:I

    iget v1, p0, Lcom/google/android/exoplayer2/util/Size;->width:I

    shl-int/lit8 v2, v1, 0x10

    ushr-int/lit8 v1, v1, 0x10

    or-int/2addr v1, v2

    xor-int/2addr v0, v1

    return v0
.end method

.method public toString()Ljava/lang/String;
    .registers 3

    .line 79
    new-instance v0, Ljava/lang/StringBuilder;

    invoke-direct {v0}, Ljava/lang/StringBuilder;-><init>()V

    iget v1, p0, Lcom/google/android/exoplayer2/util/Size;->width:I

    invoke-virtual {v0, v1}, Ljava/lang/StringBuilder;->append(I)Ljava/lang/StringBuilder;

    const-string v1, "x"

    invoke-virtual {v0, v1}, Ljava/lang/StringBuilder;->append(Ljava/lang/String;)Ljava/lang/StringBuilder;

    iget v1, p0, Lcom/google/android/exoplayer2/util/Size;->height:I

    invoke-virtual {v0, v1}, Ljava/lang/StringBuilder;->append(I)Ljava/lang/StringBuilder;

    invoke-virtual {v0}, Ljava/lang/StringBuilder;->toString()Ljava/lang/String;

    move-result-object v0

    return-object v0
.end method
