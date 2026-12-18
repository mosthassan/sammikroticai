FROM golang:1.22-alpine AS builder
WORKDIR /src

COPY go.mod ./
COPY cmd ./cmd
COPY internal ./internal

RUN go test ./... && \
    CGO_ENABLED=0 GOOS=linux go build -trimpath -ldflags="-s -w" -o /out/sam-relay ./cmd/relay

FROM alpine:3.20
RUN apk add --no-cache ca-certificates wireguard-tools tzdata
COPY --from=builder /out/sam-relay /usr/local/bin/sam-relay

EXPOSE 8080
ENTRYPOINT ["/usr/local/bin/sam-relay"]
