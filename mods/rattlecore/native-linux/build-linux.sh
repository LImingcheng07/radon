#!/usr/bin/env bash
set -euo pipefail
ROOT="$(cd "$(dirname "$0")" && pwd)"
OUT_DIR="${ROOT}/../common/src/main/resources/natives/linux-x86_64"
mkdir -p "${OUT_DIR}"

JNI_INC="${JAVA_HOME:-$(dirname "$(dirname "$(readlink -f "$(which javac)")")")}/include"
gcc -O3 -shared -fPIC -std=c11 -Wall -Wextra -Werror \
    "-I${JNI_INC}" "-I${JNI_INC}/linux" "-I${ROOT}/../native-win" \
    "${ROOT}/rattlecore_kernels_linux.c" \
    "${ROOT}/../native-win/rattlecore_jni.c" \
    -ldl -lpthread \
    -Wl,-rpath,'$ORIGIN' \
    -o "${OUT_DIR}/librattlecore_native.so"

ls -lh "${OUT_DIR}/librattlecore_native.so"
