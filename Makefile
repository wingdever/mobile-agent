ADB := /opt/android-toolchain/android-sdk/platform-tools/adb
PKG := com.wing.mobileagent
APK := app/build/outputs/apk/debug/app-debug.apk

.PHONY: deploy build install start stop log toolchain
.NOTPARALLEL:

deploy: stop build install start

build:
	bash scripts/build-app.sh

install:
	$(ADB) install -r $(APK)

start:
	$(ADB) shell am start -n $(PKG)/.MainActivity

stop:
	$(ADB) shell am force-stop $(PKG)

log:
	$(ADB) logcat --pid=$$($(ADB) shell pidof -s $(PKG))

toolchain:
	bash scripts/install-toolchain.sh
