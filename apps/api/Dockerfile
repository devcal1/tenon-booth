# Scooch API. Build from the repo root: docker build -f apps/api/Dockerfile .
FROM node:24-alpine
RUN npm install -g pnpm@11.23.0 && apk add --no-cache tini restic rsync postgresql17-client
WORKDIR /app
COPY package.json pnpm-lock.yaml pnpm-workspace.yaml tsconfig.base.json ./
COPY packages/shared ./packages/shared
COPY apps/api ./apps/api
RUN pnpm install --frozen-lockfile --prod --filter @tenon/api... && rm -rf apps/api/test /root/.cache /root/.local/share/pnpm
ENV NODE_ENV=production PORT=8640 PHOTO_DIR=/data/photos
USER node
WORKDIR /app/apps/api
EXPOSE 8640
HEALTHCHECK --interval=30s --timeout=5s --start-period=20s CMD wget -qO- http://127.0.0.1:8640/health || exit 1
ENTRYPOINT ["/sbin/tini", "--"]
CMD ["node", "src/server.ts"]
