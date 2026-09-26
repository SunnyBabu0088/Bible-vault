FROM node:20-alpine

# Set production environment
ENV NODE_ENV=production
ENV PORT=3000

WORKDIR /app

# Install dependencies with security-first caching
COPY package*.json ./
RUN npm ci --only=production && npm cache clean --force

# Copy application files (secrets excluded via .dockerignore)
COPY --chown=node:node . .

# Run as non-root user
USER node

EXPOSE 3000

# Built-in container healthcheck using /health endpoint
HEALTHCHECK --interval=30s --timeout=5s --start-period=10s --retries=3 \
  CMD node -e "require('http').get('http://localhost:' + (process.env.PORT || 3000) + '/health', (res) => process.exit(res.statusCode === 200 ? 0 : 1)).on('error', () => process.exit(1));"

# Graceful shutdown signal
STOPSIGNAL SIGTERM

# GEMINI_API_KEY must be injected at runtime via environment or orchestrator secrets
CMD ["node", "server.js"]
