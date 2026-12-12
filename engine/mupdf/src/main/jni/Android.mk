# SPDX-License-Identifier: AGPL-3.0-or-later
# The engine's own native library (ndk-build, the NDK pinned in engine/mupdf/build.gradle.kts): libfoldmark_purge.so, see foldmark_purge.c.

LOCAL_PATH := $(call my-dir)

include $(CLEAR_VARS)
LOCAL_MODULE := foldmark_purge
LOCAL_SRC_FILES := foldmark_purge.c
LOCAL_CFLAGS := -Wall -Wextra -Werror
# 16 KB pages (NFR-28): the NDK r28+ links this way by default; said here as well so that an older NDK cannot quietly make 4 KB segments
LOCAL_LDFLAGS := -Wl,-z,max-page-size=16384
include $(BUILD_SHARED_LIBRARY)
