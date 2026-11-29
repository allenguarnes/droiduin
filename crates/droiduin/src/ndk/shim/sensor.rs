//! `ASensorManager` (libandroid) with no sensors, as the Java `SensorManager`: the sensor
//! list is empty, default sensors are null, and an event queue can be made (games make one
//! before asking for sensors) but never has events. Enabling a sensor fails with `-EINVAL`.
//! With no `ASensor*` to ask about, its getters still bind (libraries import them all,
//! Google Photos' `libnative.so` `ASensor_getName`) and answer for none: null strings,
//! zero numbers, false.
//!
//! Spec reference: NDK `android/sensor.h` @ android-15.0.0_r36.

use std::{
    ffi::{c_int, c_void},
    ptr,
};

/// The one `ASensorManager*` (never dereferenced by apps).
static MANAGER: u8 = 0;
/// The empty `ASensorList` (`ASensorRef const*`).
static EMPTY: [usize; 1] = [0];

pub(super) fn lookup(name: &[u8]) -> Option<usize> {
    Some(match name {
        b"ASensorManager_getInstance" | b"ASensorManager_getInstanceForPackage" => {
            manager as *const () as usize
        }
        b"ASensorManager_getSensorList" | b"ASensorManager_getDynamicSensorList" => {
            sensor_list as *const () as usize
        }
        b"ASensorManager_getDefaultSensor" | b"ASensorManager_getDefaultSensorEx" => {
            no_sensor as *const () as usize
        }
        b"ASensorManager_createEventQueue" => create_queue as *const () as usize,
        b"ASensorManager_destroyEventQueue" => destroy_queue as *const () as usize,
        b"ASensorEventQueue_getEvents" | b"ASensorEventQueue_hasEvents" => {
            zero as *const () as usize
        }
        b"ASensorEventQueue_enableSensor"
        | b"ASensorEventQueue_disableSensor"
        | b"ASensorEventQueue_setEventRate"
        | b"ASensorEventQueue_registerSensor"
        | b"ASensorEventQueue_requestAdditionalInfoEvents"
        | b"ASensorManager_createSharedMemoryDirectChannel"
        | b"ASensorManager_createHardwareBufferDirectChannel"
        | b"ASensorManager_configureDirectReport" => invalid as *const () as usize,
        b"ASensorManager_destroyDirectChannel" => nothing as *const () as usize,
        b"ASensor_getName"
        | b"ASensor_getVendor"
        | b"ASensor_getStringType"
        | b"ASensor_getType"
        | b"ASensor_getMinDelay"
        | b"ASensor_getFifoMaxEventCount"
        | b"ASensor_getFifoReservedEventCount"
        | b"ASensor_getReportingMode"
        | b"ASensor_isWakeUpSensor"
        | b"ASensor_isDirectChannelTypeSupported"
        | b"ASensor_getHighestDirectReportRateLevel"
        | b"ASensor_getHandle" => zero as *const () as usize,
        b"ASensor_getResolution" => zero_float as *const () as usize,
        _ => return None,
    })
}

extern "C" fn manager() -> *const u8 {
    &MANAGER
}

/// # Safety
/// `list` is writable.
unsafe extern "C" fn sensor_list(_m: *const c_void, list: *mut *const usize) -> c_int {
    if !list.is_null() {
        // SAFETY: per the contract.
        unsafe { *list = EMPTY.as_ptr() };
    }
    0
}

extern "C" fn no_sensor() -> *const c_void {
    ptr::null()
}

/// An `ASensorEventQueue*`: nothing to hold.
extern "C" fn create_queue() -> *mut c_void {
    Box::into_raw(Box::new(0u8)).cast()
}

/// # Safety
/// `q` is null or from [`create_queue`], not used afterwards.
unsafe extern "C" fn destroy_queue(_m: *const c_void, q: *mut c_void) -> c_int {
    if !q.is_null() {
        // SAFETY: per the contract.
        drop(unsafe { Box::from_raw(q.cast::<u8>()) });
    }
    0
}

extern "C" fn zero() -> isize {
    0
}

extern "C" fn zero_float() -> f32 {
    0.0
}

extern "C" fn invalid() -> c_int {
    -::libc::EINVAL
}

extern "C" fn nothing() {}
