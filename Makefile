SHELL := /bin/bash

# Docker image names
PATCHER_IMAGE ?= nspanel-patcher
SCREENSAVER_IMAGE ?= screensaver-builder

# Inputs/outputs
JAR ?= services.jar
VDEX ?= vdex
OUT ?= out

.PHONY: all patch screensaver clean patcher-image screensaver-image

all: patch

patcher-image:
	@echo "[i] Building $(PATCHER_IMAGE) image"
	docker build -t $(PATCHER_IMAGE) -f patcher/Dockerfile .

screensaver-image:
	@echo "[i] Building $(SCREENSAVER_IMAGE) image"
	docker build -t $(SCREENSAVER_IMAGE) screensaver

# Full framework patch (prep -> patch -> build) inside Docker
patch: patcher-image
	@echo "[i] Patching framework from $(JAR) (vdex: $(VDEX)) -> $(OUT)"
	bash scripts/patch-services-docker.sh --image $(PATCHER_IMAGE) --jar $(JAR) --vdex $(VDEX) --out $(OUT)

# Build the wake controller APK via the provided local script
screensaver:
	bash screensaver/build-local.sh

clean:
	rm -rf out out_vdex vdex dist out_orig 2>/dev/null || true
	rm -f services.jar services.jar.orig 2>/dev/null || true
	rm -f logs.txt 2>/dev/null || true
