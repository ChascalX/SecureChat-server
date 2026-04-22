# ── Build stage ───────────────────────────────────────────────────────────────
FROM eclipse-temurin:21-jdk-alpine AS build

WORKDIR /app
COPY SecureChatMultiDevice.java .

# Compile
RUN javac SecureChatMultiDevice.java

# Package into a fat JAR (no external deps — pure Java SE)
RUN mkdir -p fat && \
    cp *.class fat/ && \
    printf "Manifest-Version: 1.0\nMain-Class: SecureChatMultiDevice\n\n" > fat/MANIFEST.MF && \
    cd fat && jar cfm ../SecureChatMultiDevice.jar MANIFEST.MF *.class && \
    cd .. && rm -rf fat

# ── Runtime stage ─────────────────────────────────────────────────────────────
FROM eclipse-temurin:21-jre-alpine

WORKDIR /app
COPY --from=build /app/SecureChatMultiDevice.jar .

# Default data directory — mount a Railway volume here for persistence
ENV SECURECHAT_DATA=/data
RUN mkdir -p /data

# Railway injects PORT automatically; default 9876 for local testing
ENV PORT=9876

EXPOSE 9876

# Run in headless server mode (no Swing/display needed)
CMD ["java", "-jar", "SecureChatMultiDevice.jar", "--server"]
