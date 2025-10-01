# Base image; on Apple Silicon this will be arm64 at build time.
# We will install amd64 runtime libs to run x86_64 aapt2 under qemu.
FROM debian:bookworm-slim

ENV DEBIAN_FRONTEND=noninteractive \
    ANDROID_SDK_ROOT=/opt/android-sdk \
    ANDROID_HOME=/opt/android-sdk \
    PATH=/opt/android-sdk/cmdline-tools/latest/bin:/opt/android-sdk/platform-tools:/opt/gradle/bin:${PATH}

RUN apt-get update && apt-get install -y --no-install-recommends \
      openjdk-17-jdk-headless \
      wget curl unzip zip ca-certificates \
    && rm -rf /var/lib/apt/lists/*

# Install amd64 runtime libs so x86_64 aapt2 can run under qemu on arm64 hosts
RUN dpkg --add-architecture amd64 && \
    apt-get update && apt-get install -y --no-install-recommends \
      libc6:amd64 libstdc++6:amd64 zlib1g:amd64 \
    && rm -rf /var/lib/apt/lists/*

# Paranoia: ensure /lib64 loader path resolves even if libc layout differs
RUN mkdir -p /lib64 && set -eux; \
    if [ ! -e /lib64/ld-linux-x86-64.so.2 ]; then \
      if [ -e /lib/x86_64-linux-gnu/ld-linux-x86-64.so.2 ]; then \
        ln -s /lib/x86_64-linux-gnu/ld-linux-x86-64.so.2 /lib64/ld-linux-x86-64.so.2 || true; \
      elif ls /lib/x86_64-linux-gnu/ld-*.so >/dev/null 2>&1; then \
        ln -s $(ls /lib/x86_64-linux-gnu/ld-*.so | head -n1) /lib64/ld-linux-x86-64.so.2 || true; \
      fi; \
    fi

# Android commandline-tools and SDK components (API 27 to match Android 8.1)
RUN mkdir -p /opt/android-sdk/cmdline-tools && \
    cd /tmp && \
    wget -q https://dl.google.com/android/repository/commandlinetools-linux-11076708_latest.zip -O cmdline-tools.zip && \
    unzip -q cmdline-tools.zip && rm cmdline-tools.zip && \
    mv cmdline-tools /opt/android-sdk/cmdline-tools/latest && \
    yes | sdkmanager --sdk_root=$ANDROID_SDK_ROOT --licenses > /dev/null && \
    sdkmanager --sdk_root=$ANDROID_SDK_ROOT \
      "platform-tools" \
      "platforms;android-27" \
      "build-tools;27.0.3"

# Gradle (used to create wrapper and build)
RUN wget -q https://services.gradle.org/distributions/gradle-7.6.3-bin.zip -O /tmp/gradle.zip && \
    unzip -q /tmp/gradle.zip -d /opt && ln -s /opt/gradle-7.6.3 /opt/gradle && rm /tmp/gradle.zip

WORKDIR /app
COPY . /app

# Build release APK and place it under /out
RUN gradle wrapper --gradle-version 7.6.3 && \
    ./gradlew --no-daemon assembleRelease && \
    mkdir -p /out && \
    cp app/build/outputs/apk/release/app-release.apk /out/screensaver-backlight-helper.apk

CMD ["bash"]
