FROM docker.m.daocloud.io/library/node:22-alpine

WORKDIR /app

COPY package.json ./
RUN npm install --omit=dev --registry=https://registry.npmmirror.com

COPY data ./data
COPY src ./src

ENV PORT=11010
EXPOSE 11010

CMD ["npm", "start"]
