FROM node:22-alpine
WORKDIR /app
COPY package.json package-lock.json ./
RUN npm ci --omit=dev --registry=https://registry.npmmirror.com
COPY server.js fake-deepseek.js ./
COPY lib ./lib
ENV PORT=18080
EXPOSE 18080
CMD ["npm", "start"]
