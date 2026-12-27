# Library parts that only the device tests use, so they can run against the exact app people get. Made by tools/test_keeps.py.
-keep class androidx.compose.runtime.internal.StabilityInferred
-keep class androidx.concurrent.futures.AbstractResolvableFuture {
  void addListener(java.lang.Runnable, java.util.concurrent.Executor);
  java.lang.Object getUninterruptibly(java.util.concurrent.Future);
}
-keep class androidx.concurrent.futures.CallbackToFutureAdapter$Completer {
  boolean set(java.lang.Object);
  boolean setException(java.lang.Throwable);
}
-keep class androidx.concurrent.futures.CallbackToFutureAdapter$Resolver
-keep class androidx.concurrent.futures.CallbackToFutureAdapter {
  com.google.common.util.concurrent.ListenableFuture getFuture(androidx.concurrent.futures.CallbackToFutureAdapter$Resolver);
}
-keep class androidx.concurrent.futures.DirectExecutor {
  androidx.concurrent.futures.DirectExecutor INSTANCE;
}
-keep class androidx.concurrent.futures.ResolvableFuture {
  androidx.concurrent.futures.ResolvableFuture create();
  boolean set(java.lang.Object);
  boolean setException(java.lang.Throwable);
}
-keep class androidx.core.view.ViewGroupKt {
  kotlin.sequences.Sequence getChildren(android.view.ViewGroup);
}
-keep class androidx.media3.common.PlaybackParameters {
  float speed;
}
-keep class androidx.media3.common.Player {
  androidx.media3.common.PlaybackParameters getPlaybackParameters();
  long getCurrentPosition();
  boolean getPlayWhenReady();
  int getPlaybackState();
  boolean isPlaying();
  void pause();
  void play();
  void seekTo(long);
}
-keep class androidx.media3.common.util.GlUtil {
  int[] EGL_CONFIG_ATTRIBUTES_RGBA_8888;
  void checkGlError();
  int createTexture(int, int, boolean);
  void focusFramebufferUsingCurrentContext(int, int, int);
  android.opengl.EGLDisplay getDefaultEglDisplay();
}
-keep class androidx.media3.exoplayer.DecoderCounters {
  void ensureUpdated();
}
-keep class androidx.media3.exoplayer.ExoPlayer {
  androidx.media3.exoplayer.PlayerMessage createMessage(androidx.media3.exoplayer.PlayerMessage$Target);
  androidx.media3.exoplayer.DecoderCounters getVideoDecoderCounters();
  boolean isScrubbingModeEnabled();
}
-keep class androidx.media3.exoplayer.PlayerMessage {
  androidx.media3.exoplayer.PlayerMessage send();
}
-keep class androidx.tracing.Trace {
  void beginSection(java.lang.String);
  void endSection();
  void forceEnableAppTracing();
}
-keep class com.google.common.util.concurrent.ListenableFuture {
  void addListener(java.lang.Runnable, java.util.concurrent.Executor);
}
-keep class kotlin.LazyKt
-keep class kotlin.LazyKt__LazyJVMKt {
  kotlin.Lazy lazy(kotlin.jvm.functions.Function0);
}
-keep class kotlin.Pair {
  java.lang.Object component1();
  java.lang.Object component2();
  java.lang.Object getFirst();
  java.lang.Object getSecond();
}
-keep class kotlin.Result$Companion
-keep class kotlin.Result {
  kotlin.Result$Companion Companion;
  java.lang.Object constructor-impl(java.lang.Object);
}
-keep class kotlin.ResultKt {
  java.lang.Object createFailure(java.lang.Throwable);
}
-keep class kotlin.TuplesKt {
  kotlin.Pair to(java.lang.Object, java.lang.Object);
}
-keep class kotlin.collections.ArraysKt___ArraysJvmKt {
  float[] copyInto$default(float[], float[], int, int, int, int, java.lang.Object);
}
-keep class kotlin.collections.ArraysKt___ArraysKt {
  int getLastIndex(double[]);
  java.lang.String joinToString$default(double[], java.lang.CharSequence, java.lang.CharSequence, java.lang.CharSequence, int, java.lang.CharSequence, kotlin.jvm.functions.Function1, int, java.lang.Object);
  double maxOrThrow(double[]);
  double minOrThrow(double[]);
  java.util.List toList(byte[]);
}
-keep class kotlin.collections.CollectionsKt__IterablesKt {
  int collectionSizeOrDefault(java.lang.Iterable, int);
}
-keep class kotlin.collections.CollectionsKt___CollectionsKt {
  java.lang.String joinToString$default(java.lang.Iterable, java.lang.CharSequence, java.lang.CharSequence, java.lang.CharSequence, int, java.lang.CharSequence, kotlin.jvm.functions.Function1, int, java.lang.Object);
  java.util.List take(java.lang.Iterable, int);
  float[] toFloatArray(java.util.Collection);
}
-keep class kotlin.collections.IntIterator {
  int nextInt();
}
-keep class kotlin.collections.MapsKt
-keep class kotlin.collections.MapsKt__MapsJVMKt {
  int mapCapacity(int);
}
-keep class kotlin.collections.MapsKt__MapsKt {
  java.lang.Object getValue(java.util.Map, java.lang.Object);
  java.util.Map mapOf(kotlin.Pair[]);
}
-keep class kotlin.collections.SetsKt
-keep class kotlin.collections.SetsKt__SetsKt {
  java.util.Set setOf(java.lang.Object[]);
}
-keep class kotlin.coroutines.ContinuationKt {
  kotlin.coroutines.Continuation createCoroutine(kotlin.jvm.functions.Function1, kotlin.coroutines.Continuation);
}
-keep class kotlin.coroutines.intrinsics.IntrinsicsKt
-keep class kotlin.coroutines.intrinsics.IntrinsicsKt__IntrinsicsJvmKt {
  kotlin.coroutines.Continuation intercepted(kotlin.coroutines.Continuation);
}
-keep class kotlin.coroutines.intrinsics.IntrinsicsKt__IntrinsicsKt {
  java.lang.Object getCOROUTINE_SUSPENDED();
}
-keep class kotlin.coroutines.jvm.internal.DebugProbesKt {
  void probeCoroutineSuspended(kotlin.coroutines.Continuation);
}
-keep class kotlin.coroutines.jvm.internal.SuspendFunction
-keep class kotlin.internal.ProgressionUtilKt {
  int getProgressionLastElement(int, int, int);
}
-keep class kotlin.io.ByteStreamsKt {
  long copyTo$default(java.io.InputStream, java.io.OutputStream, int, int, java.lang.Object);
  byte[] readBytes(java.io.InputStream);
}
-keep class kotlin.io.CloseableKt {
  void closeFinally(java.io.Closeable, java.lang.Throwable);
}
-keep class kotlin.io.FilesKt
-keep class kotlin.io.FilesKt__FileReadWriteKt {
  void writeBytes(java.io.File, byte[]);
  void writeText$default(java.io.File, java.lang.String, java.nio.charset.Charset, int, java.lang.Object);
}
-keep class kotlin.io.FilesKt__UtilsKt {
  boolean deleteRecursively(java.io.File);
}
-keep class kotlin.jdk7.AutoCloseableKt {
  void closeFinally(java.lang.AutoCloseable, java.lang.Throwable);
}
-keep class kotlin.jvm.JvmName
-keep class kotlin.jvm.JvmStatic
-keep class kotlin.jvm.internal.FunctionReferenceImpl {
  <init>(int, java.lang.Object, java.lang.Class, java.lang.String, java.lang.String, int);
}
-keep class kotlin.jvm.internal.Ref$BooleanRef {
  <init>();
}
-keep class kotlin.jvm.internal.Ref$IntRef {
  <init>();
}
-keep class kotlin.jvm.internal.Ref$ObjectRef {
  <init>();
}
-keep class kotlin.jvm.internal.SourceDebugExtension
-keep class kotlin.jvm.internal.SpreadBuilder {
  <init>(int);
  void add(java.lang.Object);
  void addSpread(java.lang.Object);
  int size();
  java.lang.Object[] toArray(java.lang.Object[]);
}
-keep class kotlin.jvm.internal.StringCompanionObject {
  kotlin.jvm.internal.StringCompanionObject INSTANCE;
}
-keep class kotlin.math.MathKt__MathJVMKt {
  double log2(double);
}
-keep class kotlin.ranges.IntProgression {
  int getFirst();
  int getLast();
  int getStep();
}
-keep class kotlin.ranges.IntRange {
  <init>(int, int);
}
-keep class kotlin.ranges.RangesKt
-keep class kotlin.ranges.RangesKt___RangesKt {
  double coerceAtLeast(double, double);
  int coerceAtLeast(int, int);
  int coerceAtMost(int, int);
  double coerceIn(double, double, double);
  float coerceIn(float, float, float);
  int coerceIn(int, int, int);
  kotlin.ranges.IntProgression step(kotlin.ranges.IntProgression, int);
  kotlin.ranges.IntRange until(int, int);
}
-keep class kotlin.text.StringsKt
-keep class kotlin.text.StringsKt__StringsJVMKt {
  boolean endsWith$default(java.lang.String, java.lang.String, boolean, int, java.lang.Object);
}
-keep class kotlin.text.StringsKt__StringsKt {
  boolean contains$default(java.lang.CharSequence, java.lang.CharSequence, boolean, int, java.lang.Object);
  java.lang.String substringAfter$default(java.lang.String, char, java.lang.String, int, java.lang.Object);
  java.lang.String substringBefore$default(java.lang.String, char, java.lang.String, int, java.lang.Object);
}
-keep class kotlin.time.Duration$Companion
-keep class kotlin.time.Duration {
  kotlin.time.Duration$Companion Companion;
}
-keep class kotlin.time.DurationKt {
  long toDuration(int, kotlin.time.DurationUnit);
}
-keep class kotlin.time.DurationUnit {
  kotlin.time.DurationUnit SECONDS;
}
-keep class kotlinx.coroutines.BuildersKt {
  kotlinx.coroutines.Deferred async(kotlinx.coroutines.CoroutineScope, kotlin.coroutines.CoroutineContext, kotlinx.coroutines.CoroutineStart, kotlin.jvm.functions.Function2);
  java.lang.Object runBlocking(kotlin.coroutines.CoroutineContext, kotlin.jvm.functions.Function2);
  java.lang.Object runBlocking$default(kotlin.coroutines.CoroutineContext, kotlin.jvm.functions.Function2, int, java.lang.Object);
}
-keep class kotlinx.coroutines.CancellableContinuation$DefaultImpls {
  boolean cancel$default(kotlinx.coroutines.CancellableContinuation, java.lang.Throwable, int, java.lang.Object);
}
-keep class kotlinx.coroutines.CancellableContinuation {
  void invokeOnCancellation(kotlin.jvm.functions.Function1);
  void resume(java.lang.Object, kotlin.jvm.functions.Function1);
}
-keep class kotlinx.coroutines.CancellableContinuationImpl {
  <init>(kotlin.coroutines.Continuation, int);
}
-keep class kotlinx.coroutines.Deferred {
  java.lang.Object await(kotlin.coroutines.Continuation);
}
-keep class kotlinx.coroutines.Dispatchers {
  kotlinx.coroutines.MainCoroutineDispatcher getMain();
  kotlinx.coroutines.CoroutineDispatcher getUnconfined();
}
-keep class kotlinx.coroutines.ExecutorsKt {
  kotlinx.coroutines.CoroutineDispatcher from(java.util.concurrent.Executor);
}
-keep class kotlinx.coroutines.Job$DefaultImpls {
  void cancel$default(kotlinx.coroutines.Job, java.util.concurrent.CancellationException, int, java.lang.Object);
}
-keep class kotlinx.coroutines.MainCoroutineDispatcher
-keep class kotlinx.coroutines.TimeoutKt {
  java.lang.Object withTimeout-KLykuaI(long, kotlin.jvm.functions.Function2, kotlin.coroutines.Continuation);
}
-keep class kotlin.coroutines.jvm.internal.SuspendLambda {
  <init>(int, kotlin.coroutines.Continuation);
}
-keep class kotlin.collections.CollectionsKt__CollectionsKt {
  void throwCountOverflow();
}
-keep class kotlin.collections.CollectionsKt___CollectionsKt {
  java.util.List drop(java.lang.Iterable, int);
}
-keep class kotlin.text.StringsKt__StringsJVMKt {
  boolean startsWith$default(java.lang.String, java.lang.String, boolean, int, java.lang.Object);
}
-keep class androidx.media3.common.util.Size {
  int getHeight();
}
-keep class kotlin.collections.CollectionsKt___CollectionsKt {
  float maxOrThrow(java.lang.Iterable);
  float minOrThrow(java.lang.Iterable);
}
-keep class kotlin.collections.CollectionsKt__CollectionsKt {
  kotlin.ranges.IntRange getIndices(java.util.Collection);
}
-keep class kotlin.NoWhenBranchMatchedException {
  <init>();
}
-keep class kotlin.comparisons.ComparisonsKt
-keep class kotlin.comparisons.ComparisonsKt___ComparisonsJvmKt {
  float maxOf(float, float[]);
}
