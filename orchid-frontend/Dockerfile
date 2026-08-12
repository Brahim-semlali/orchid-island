# Build stage
FROM node:20-alpine AS build

WORKDIR /app

# Accept build arguments for React app environment
ARG REACT_APP_API_URL
ENV REACT_APP_API_URL=${REACT_APP_API_URL}

# Install dependencies
COPY package.json package-lock.json ./
RUN npm ci --legacy-peer-deps || npm install --legacy-peer-deps

# Copy source code and build production assets
COPY . .
RUN npm run build

# Nginx production stage
FROM nginx:1.25-alpine

# Copy built frontend assets
COPY --from=build /app/build /usr/share/nginx/html

# Copy custom Nginx configuration
COPY nginx.conf /etc/nginx/conf.d/default.conf

EXPOSE 80

CMD ["nginx", "-g", "daemon off;"]
