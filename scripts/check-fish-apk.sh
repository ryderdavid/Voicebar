#!/bin/sh
set -eu
for apk in "$2"/*.apk; do
    code=$("$1" dex code --class org.msgpack.core.buffer.MessageBufferU "$apk")
    for sig in '([BII)V' '(Ljava/nio/ByteBuffer;)V'; do
        if ! printf '%s\n' "$code" | grep '^\.method ' | grep -F "<init>$sig" >/dev/null; then
            echo "$apk: missing MessageBufferU constructor $sig for Fish Audio" >&2
            exit 1
        fi
    done
done
