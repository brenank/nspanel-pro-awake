SHELL := /bin/bash

# Docker image names
PATCHER_IMAGE ?= nspanel-patcher
WAKE_CONTROLLER_IMAGE ?= wake-controller-builder

# Inputs/outputs
JAR ?= services.jar
VDEX ?= vdex
OUT ?= out

.PHONY: all patch wake-controller screensaver clean patcher-image wake-controller-image screensaver-image

all: patch

patcher-image:
	@echo "[i] Building $(PATCHER_IMAGE) image"
	docker build -t $(PATCHER_IMAGE) -f patcher/Dockerfile .

wake-controller-image:
	@echo "[i] Building $(WAKE_CONTROLLER_IMAGE) image"
	docker build -t $(WAKE_CONTROLLER_IMAGE) screensaver

screensaver-image: wake-controller-image

# Full framework patch (prep -> patch -> build) inside Docker
patch: patcher-image
	@echo "[i] Patching framework from $(JAR) (vdex: $(VDEX)) -> $(OUT)"
	bash scripts/patch-services-docker.sh --image $(PATCHER_IMAGE) --jar $(JAR) --vdex $(VDEX) --out $(OUT)

# Build the wake controller APK via the provided local script
wake-controller:
	bash screensaver/build-local.sh

screensaver: wake-controller

clean:
	rm -rf out out_vdex vdex dist out_orig 2>/dev/null || true
	rm -f services.jar services.jar.orig 2>/dev/null || true
	rm -f logs.txt 2>/dev/null || true
