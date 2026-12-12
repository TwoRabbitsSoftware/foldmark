# SPDX-License-Identifier: AGPL-3.0-or-later
# Only the two 64-bit ABIs, as for MuPDF's libraries (their 32-bit ones are not 16 KB aligned, so the app ships none); the oldest Android is the app's minSdk.
APP_ABI := arm64-v8a x86_64
APP_PLATFORM := android-29
APP_STL := none
