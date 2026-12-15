FROM node:26-slim AS build
WORKDIR /src
ENV NEXT_TELEMETRY_DISABLED=1
COPY package.json package-lock.json ./
COPY src/contracts ./src/contracts
# postinstall generates the contract types, so it needs the contracts above.
RUN npm ci
COPY . .
# NEXT_PUBLIC_WS_URL is left unset on purpose: the socket then uses the page's own host.
RUN npm run build

FROM node:26-slim AS runtime
# Security fixes the base image doesn't have yet. CI never caches this stage, so they stay current.
RUN apt-get update && apt-get upgrade --yes && rm -rf /var/lib/apt/lists/*
# The server only needs node, and npm's own dependencies would be more to patch.
RUN rm -rf /usr/local/lib/node_modules /usr/local/bin/npm /usr/local/bin/npx
WORKDIR /app
ENV NODE_ENV=production NEXT_TELEMETRY_DISABLED=1 HOSTNAME=0.0.0.0 PORT=3000
COPY --from=build /src/.next/standalone ./
COPY --from=build /src/.next/static ./.next/static
COPY --from=build /src/public ./public
USER 10001:10001
EXPOSE 3000
CMD ["node", "server.js"]
