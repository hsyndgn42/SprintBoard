# Builds the SprintBoard image. Red Hat UBI images are used because OpenShift clusters can
# usually pull them without extra registry credentials.
#
# Optional build arguments for networks that only reach internal mirrors:
#   NPM_REGISTRY      e.g. https://nexus.example/repository/npm-proxy/
#   MAVEN_MIRROR_URL  e.g. https://nexus.example/repository/maven-public/
# The base images can come from a nearer registry instead (see deploy/openshift/base-images.yaml).
ARG UI_IMAGE=registry.access.redhat.com/ubi9/nodejs-20
ARG BUILD_IMAGE=registry.access.redhat.com/ubi9/openjdk-21
ARG RUNTIME_IMAGE=registry.access.redhat.com/ubi9/openjdk-21-runtime

FROM ${UI_IMAGE} AS ui
ARG NPM_REGISTRY=""
USER root
WORKDIR /src
COPY frontend/package.json frontend/package-lock.json frontend/
RUN echo "npm registry: $(npm config get registry), proxy: ${HTTPS_PROXY:-${https_proxy:-none}}" \
 && cd frontend && if [ -n "$NPM_REGISTRY" ]; then npm config set registry "$NPM_REGISTRY"; fi \
 && npm ci --no-audit --no-fund
COPY frontend/ frontend/
ENV NG_CLI_ANALYTICS=false
RUN cd frontend && npm run build

FROM ${BUILD_IMAGE} AS build
ARG MAVEN_MIRROR_URL=""
USER root
WORKDIR /src
COPY deploy/docker/maven-settings.sh /tmp/maven-settings.sh
RUN sh /tmp/maven-settings.sh /tmp/maven-settings.xml
COPY pom.xml ./
COPY .mvn/ .mvn/
RUN mvn -B -q -s /tmp/maven-settings.xml dependency:go-offline -Dexec.skip=true || true
COPY service/ service/
COPY --from=ui /src/service/src/main/resources/static/ service/src/main/resources/static/
# The UI was built in the previous stage, so Maven must not run npm again. Tests run in CI/locally.
RUN mvn -B -s /tmp/maven-settings.xml package -DskipTests -Dexec.skip=true

FROM ${RUNTIME_IMAGE}
COPY --from=build /src/target/sprintboard-service-0.1.0.jar /deployments/sprintboard.jar
USER root
# OpenShift runs the container with a random UID in group 0, so the working directory must be group-writable.
RUN mkdir -p /data && chgrp -R 0 /data && chmod -R g=u /data
USER 185
WORKDIR /data
ENV SPRINTBOARD_BIND_ADDRESS=0.0.0.0 \
    SPRINTBOARD_PORT=4181 \
    TZ=Europe/Istanbul \
    LANG=C.UTF-8
EXPOSE 4181
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-Dstdout.encoding=UTF-8", "-Dstderr.encoding=UTF-8", "-Duser.timezone=Europe/Istanbul", "-jar", "/deployments/sprintboard.jar"]
