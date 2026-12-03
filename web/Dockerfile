FROM node:24.19.0-bookworm-slim@sha256:a9f5f7c91a432850b2a8a7797adf5eadb6c733ceed61167806cee7ea7fbc29df AS build
WORKDIR /build
COPY package.json package-lock.json ./
RUN npm ci --no-audit --no-fund
COPY tsconfig.json vite.config.ts index.html ./
COPY src src
RUN npm run build
RUN npm prune --omit=dev --ignore-scripts --no-audit --no-fund \
    && mkdir -p /third-party \
    && (cd node_modules && find . -type f \( -iname 'LICENSE*' -o -iname 'NOTICE*' -o -iname 'COPYING*' \) \
         -exec cp --parents '{}' /third-party/ ';')

FROM nginx:1.30.8-alpine@sha256:8eb04fe3b385090e9aa02961f77398ad09b6bf33ab07f6669a5bb7acce22c0d3
RUN release="$(cut -d. -f1,2 /etc/alpine-release)" \
    && apk --repositories-file /dev/null --repository "https://dl-3.alpinelinux.org/alpine/v${release}/main" upgrade --no-cache
COPY nginx.conf /etc/nginx/conf.d/default.conf
COPY --from=build /build/dist /usr/share/nginx/html
COPY --from=build /third-party /usr/share/licenses/manulattice/npm
COPY --from=project_legal /LICENSE /THIRD_PARTY.md /usr/share/licenses/manulattice/
LABEL org.opencontainers.image.source="https://github.com/W205614/ManuLattice" \
      org.opencontainers.image.licenses="MIT"
EXPOSE 8080
