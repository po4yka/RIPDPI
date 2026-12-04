use jni::{Env, EnvUnowned, InitArgsBuilder, JNIVersion, JavaVM};
use std::sync::Mutex;
use std::sync::{LazyLock, OnceLock};

use super::*;

static TEST_JVM: OnceLock<JavaVM> = OnceLock::new();
static JNI_TEST_MUTEX: LazyLock<Mutex<()>> = LazyLock::new(|| Mutex::new(()));

#[test]
fn throw_helpers_map_expected_java_exception_classes() {
    let _serial = JNI_TEST_MUTEX.lock().expect("lock android-support JNI tests");

    with_unowned_env(|env| {
        throw_illegal_argument(env, "bad arg");
        assert_eq!(take_exception(env), "java.lang.IllegalArgumentException: bad arg");
    });

    with_unowned_env(|env| {
        throw_illegal_state(env, "bad state");
        assert_eq!(take_exception(env), "java.lang.IllegalStateException: bad state");
    });

    with_unowned_env(|env| {
        throw_io_exception(env, "disk boom");
        assert_eq!(take_exception(env), "java.io.IOException: disk boom");
    });

    with_unowned_env(|env| {
        throw_runtime_exception(env, "runtime boom");
        assert_eq!(take_exception(env), "java.lang.RuntimeException: runtime boom");
    });
}

#[test]
fn describe_exception_reads_and_clears_pending_exception() {
    let _serial = JNI_TEST_MUTEX.lock().expect("lock android-support JNI tests");

    with_env(|env| {
        let err = env
            .throw_new(jni::jni_str!("java/lang/RuntimeException"), jni::jni_str!("direct boom"))
            .expect_err("throw direct runtime exception");
        assert!(matches!(err, jni::errors::Error::JavaException));

        with_borrowed_unowned_env(env, |env| {
            assert_eq!(describe_exception(env), Some("java.lang.RuntimeException: direct boom".to_string()));
            assert!(describe_exception(env).is_none(), "describe_exception should clear the pending throwable");
        });
    });
}

#[test]
fn describe_exception_returns_none_when_no_exception_is_pending() {
    let _serial = JNI_TEST_MUTEX.lock().expect("lock android-support JNI tests");

    with_unowned_env(|env| {
        assert!(describe_exception(env).is_none());
    });
}

fn test_jvm() -> &'static JavaVM {
    TEST_JVM.get_or_init(|| {
        let args = InitArgsBuilder::new()
            .version(JNIVersion::V1_8)
            .option("-Xcheck:jni")
            .build()
            .expect("build test JVM init args");
        JavaVM::new(args).expect("create in-process test JVM")
    })
}

fn with_env<R>(f: impl FnOnce(&mut Env<'_>) -> R) -> R {
    test_jvm()
        .attach_current_thread(|env| Ok::<R, jni::errors::Error>(f(env)))
        .expect("attach current thread to test JVM")
}

fn with_unowned_env<R>(f: impl FnOnce(&mut EnvUnowned<'_>) -> R) -> R {
    with_env(|env| with_borrowed_unowned_env(env, f))
}

fn with_borrowed_unowned_env<R>(env: &mut Env<'_>, f: impl FnOnce(&mut EnvUnowned<'_>) -> R) -> R {
    // SAFETY: `env` is attached for this callback scope, and the unowned wrapper
    // is only used synchronously before the callback returns.
    let mut unowned_env = unsafe { EnvUnowned::from_raw(env.get_raw()) };
    f(&mut unowned_env)
}

fn take_exception(env: &mut EnvUnowned<'_>) -> String {
    describe_exception(env).expect("expected Java exception")
}
