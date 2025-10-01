FROM debian:bookworm-slim

# Install basics + build/runtime deps for vdexExtractor
RUN apt-get update && \
    apt-get install -y --no-install-recommends \
      ca-certificates \
      openjdk-17-jre-headless \
      wget unzip zip git python3 \
      make cmake build-essential \
      libz-dev liblz4-dev liblzma-dev libzstd-dev \
    && rm -rf /var/lib/apt/lists/*

# Smali/baksmali 2.5.2 (stable, includes Main classes)
RUN mkdir -p /usr/local/lib/smali && \
    wget -qO /usr/local/lib/smali/baksmali.jar \
      https://repo1.maven.org/maven2/org/smali/baksmali/2.5.2/baksmali-2.5.2.jar && \
    wget -qO /usr/local/lib/smali/smali.jar \
      https://repo1.maven.org/maven2/org/smali/smali/2.5.2/smali-2.5.2.jar && \
    wget -qO /usr/local/lib/smali/dexlib2.jar \
      https://repo1.maven.org/maven2/org/smali/dexlib2/2.5.2/dexlib2-2.5.2.jar && \
    wget -qO /usr/local/lib/smali/util.jar \
      https://repo1.maven.org/maven2/org/smali/util/2.5.2/util-2.5.2.jar && \
    wget -qO /usr/local/lib/smali/jcommander.jar \
      https://repo1.maven.org/maven2/com/beust/jcommander/1.72/jcommander-1.72.jar && \
    wget -qO /usr/local/lib/smali/guava.jar \
      https://repo1.maven.org/maven2/com/google/guava/guava/27.1-android/guava-27.1-android.jar && \
    wget -qO /usr/local/lib/smali/antlr-runtime.jar \
      https://repo1.maven.org/maven2/org/antlr/antlr-runtime/3.5.2/antlr-runtime-3.5.2.jar && \
    printf '%s\n' '#!/usr/bin/env bash' 'exec java -cp /usr/local/lib/smali/baksmali.jar:/usr/local/lib/smali/dexlib2.jar:/usr/local/lib/smali/util.jar:/usr/local/lib/smali/jcommander.jar:/usr/local/lib/smali/guava.jar:/usr/local/lib/smali/antlr-runtime.jar org.jf.baksmali.Main "$@"' \
      > /usr/local/bin/baksmali && chmod +x /usr/local/bin/baksmali && \
    printf '%s\n' '#!/usr/bin/env bash' 'exec java -cp /usr/local/lib/smali/smali.jar:/usr/local/lib/smali/dexlib2.jar:/usr/local/lib/smali/util.jar:/usr/local/lib/smali/jcommander.jar:/usr/local/lib/smali/guava.jar:/usr/local/lib/smali/antlr-runtime.jar org.jf.smali.Main "$@"' \
      > /usr/local/bin/smali && chmod +x /usr/local/bin/smali

# vdexExtractor (needed when services.jar is odex/vdex’d)
# Pin to a specific upstream commit for reproducibility
ARG VDEXEXTRACTOR_COMMIT=78f283b60ab6991fa27eeaff7d7be16409401c08
RUN git clone https://github.com/anestisb/vdexExtractor.git /opt/vdexExtractor && \
    cd /opt/vdexExtractor && \
    git checkout -q "$VDEXEXTRACTOR_COMMIT" && \
    make -C src clean && \
    make -C src \
      CFLAGS='-std=c11 -D_GNU_SOURCE -Wall -Wextra -DVERSION="docker"' && \
    install -m 0755 /opt/vdexExtractor/src/vdexExtractor /usr/local/bin/vdexExtractor

WORKDIR /workspace

# Default shell
CMD ["bash"]
