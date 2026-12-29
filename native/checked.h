#pragma once
#include "marrow.h"

static inline int32_t checked_divide(int32_t a, int32_t b, int32_t *value) {
    *value = marrow_divide(a, b);
    return marrow_rt_last_trap_code();
}

static inline int32_t checked_grayscale(const int8_t *rgb, int8_t *gray, size_t pixels) {
    marrow_grayscale((const uint8_t *)rgb, pixels * 3, (uint8_t *)gray, pixels);
    return marrow_rt_last_trap_code();
}
