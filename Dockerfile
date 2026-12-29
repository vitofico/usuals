# Reproducible Android build environment for Usuals.
#
# Why this exists: `scripts/dgradle` runs every Gradle invocation inside this
# image, so a contributor needs neither a host JDK nor an Android SDK, and CI
# and a laptop compile the same bytes. Borrowed from quire, where the same
# arrangement is what makes F-Droid reproducible-build checks tractable.
FROM --platform=linux/amd64 node:24.24.0-bookworm-slim@sha256:115c0283a4266dd3efe6c0cd3841738842d8fd66fb8b4fd2eebbaee2ff7d27b8 AS web-tests
FROM --platform=linux/amd64 eclipse-temurin:21-jdk-jammy@sha256:4b1a74fbffbe6b4e7b6f0171a472478282fb463790a51edf10e465d578f22b69

ARG ANDROID_CMDLINE_TOOLS_VERSION=11076708
# Changes with the version. Its archive also has the SHA-1 that Google lists in
# https://dl.google.com/android/repository/repository2-3.xml.
ARG ANDROID_CMDLINE_TOOLS_SHA256=2d2d50857e4eb553af5a6dc3ad507a17adf43d115264b1afc116f95c92e5e258
ARG ANDROID_PLATFORM=android-36
# AGP 8.10 builds with 35.0.0, its minimum. scripts/sign-release and
# scripts/check-apk-reproducibility run apksigner and aapt from 34.0.0.
ARG ANDROID_BUILD_TOOLS=35.0.0
ARG ANDROID_SIGNING_BUILD_TOOLS=34.0.0

ENV ANDROID_SDK_ROOT=/opt/android-sdk \
    ANDROID_HOME=/opt/android-sdk \
    GRADLE_USER_HOME=/root/.gradle \
    DEBIAN_FRONTEND=noninteractive

ENV PATH=$PATH:${ANDROID_SDK_ROOT}/cmdline-tools/latest/bin:${ANDROID_SDK_ROOT}/platform-tools

RUN apt-get update && apt-get install -y --no-install-recommends \
        curl unzip git ca-certificates python3 python3-venv util-linux \
 && rm -rf /var/lib/apt/lists/*

RUN mkdir -p ${ANDROID_SDK_ROOT}/cmdline-tools \
 && curl -fsSL -o /tmp/cmdline-tools.zip \
        https://dl.google.com/android/repository/commandlinetools-linux-${ANDROID_CMDLINE_TOOLS_VERSION}_latest.zip \
 && echo "${ANDROID_CMDLINE_TOOLS_SHA256}  /tmp/cmdline-tools.zip" | sha256sum -c - \
 && unzip -q /tmp/cmdline-tools.zip -d ${ANDROID_SDK_ROOT}/cmdline-tools \
 && mv ${ANDROID_SDK_ROOT}/cmdline-tools/cmdline-tools ${ANDROID_SDK_ROOT}/cmdline-tools/latest \
 && rm /tmp/cmdline-tools.zip

RUN yes | sdkmanager --licenses >/dev/null \
 && sdkmanager --install \
        "platform-tools" \
        "platforms;${ANDROID_PLATFORM}" \
        "build-tools;${ANDROID_BUILD_TOOLS}" \
        "build-tools;${ANDROID_SIGNING_BUILD_TOOLS}"

# Browser protocol tests use the same Docker entry point; no npm dependencies.
COPY --from=web-tests /usr/local/bin/node /usr/local/bin/node
# Fail at image build time if a Node image update needs a newer libc.
RUN node --version

WORKDIR /workspace
