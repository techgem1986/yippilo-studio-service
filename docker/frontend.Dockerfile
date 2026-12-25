# Frontend image: build the Vite SPA and serve it through nginx with a same-origin /api proxy.
FROM node:26-alpine AS build
WORKDIR /ui
# The lockfile was produced with pnpm 9.15.9; keep the build pinned to that exact version until the
# planned pnpm 12 toolchain upgrade is validated in one reviewed change.
RUN npm install -g pnpm@9.15.9
COPY yippilo-studio-ui/package.json yippilo-studio-ui/pnpm-lock.yaml ./
RUN pnpm install --frozen-lockfile
COPY yippilo-studio-ui/ ./
ARG VITE_API_MODE=http
ENV VITE_API_MODE=${VITE_API_MODE}
# Vite reads client env from .env files; materialise the selected transport mode for the build.
RUN printf 'VITE_API_MODE=%s\n' "$VITE_API_MODE" > .env.production
RUN pnpm build

FROM nginx:stable-alpine AS runtime
COPY yippilo-studio-service/docker/nginx.conf /etc/nginx/conf.d/default.conf
COPY --from=build /ui/dist /usr/share/nginx/html
EXPOSE 80
