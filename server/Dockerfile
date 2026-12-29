FROM eclipse-temurin:21-jre-jammy@sha256:f04fb34e053148344e83317976114ec3f37e4b830ec8bdab5a2fe3cecd7d010b
RUN groupadd --gid 10001 usuals && useradd --uid 10001 --gid 10001 --no-create-home --shell /usr/sbin/nologin usuals
WORKDIR /opt/usuals
# Build this distribution only through scripts/dgradle before building this image.
# Owned by root, so the server cannot change its own program. The mode covers a build made under a private umask.
COPY --chmod=755 ./ ./
USER 10001:10001
ENV JAVA_OPTS="-Xms64m -Xmx256m -XX:MaxDirectMemorySize=32m -XX:MaxMetaspaceSize=80m -XX:ReservedCodeCacheSize=32m -Xss512k -XX:ActiveProcessorCount=2 -XX:+ExitOnOutOfMemoryError"
# Names this build in the private metrics. Last, so another name rebuilds nothing above it.
ARG USUALS_BUILD=
ENV USUALS_BUILD=$USUALS_BUILD
EXPOSE 8080
ENTRYPOINT ["/opt/usuals/bin/usuals-relay"]
