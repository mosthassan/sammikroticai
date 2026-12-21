package main

import (
	"context"
	"log"
	"net/http"
	"os"
	"os/signal"
	"strings"
	"syscall"
	"time"

	"sammikrotik/cloud-relay/internal/auth"
	"sammikrotik/cloud-relay/internal/config"
	"sammikrotik/cloud-relay/internal/entitlement"
	"sammikrotik/cloud-relay/internal/firestore"
	"sammikrotik/cloud-relay/internal/gateway"
	"sammikrotik/cloud-relay/internal/registry"
	"sammikrotik/cloud-relay/internal/winbox"
)

func main() {
	logger := log.New(os.Stdout, "[sam-relay] ", log.LstdFlags|log.LUTC)
	cfg := config.LoadFromEnv()

	var saAuth *auth.GoogleServiceAccountAuth
	var fsClient firestore.Store
	if strings.TrimSpace(cfg.FirebaseServiceAccountFile) != "" || strings.TrimSpace(cfg.FirebaseServiceAccountJSON) != "" {
		loaded, err := auth.LoadServiceAccountAuth(cfg.FirebaseServiceAccountFile, cfg.FirebaseServiceAccountJSON)
		if err != nil {
			logger.Fatalf("failed to load Firebase service account: %v", err)
		}
		saAuth = loaded
		if cfg.FirebaseProjectID == "" {
			cfg.FirebaseProjectID = loaded.ProjectID()
		}
		fsClient = firestore.NewClient(saAuth)
	} else {
		logger.Println("WARNING: No Firebase Service Account configured; Firestore subscription checks will be unavailable unless RSA-2048 tokens or admin accounts are used.")
	}

	if cfg.FirebaseProjectID == "" {
		logger.Fatal("FIREBASE_PROJECT_ID is required")
	}

	verifier := auth.NewFirebaseJWTVerifier(cfg.FirebaseProjectID, os.Getenv("FIREBASE_PROJECT_NUMBER"))
	entChecker, err := entitlement.NewChecker(fsClient, cfg.RSAPublicKeyBase64, cfg.EntitlementCacheTTL)
	if err != nil {
		logger.Fatalf("failed to initialize entitlement checker: %v", err)
	}

	provisioner := &registry.LinuxPeerProvisioner{
		WGInterface:         cfg.WGInterface,
		EnableWGCLI:         cfg.EnableWGCLI,
		SSTPChapSecretsFile: cfg.SSTPChapSecretsFile,
	}
	store, err := registry.NewStore(cfg.StateFile, cfg.TunnelSubnetPrefix, cfg.TunnelServerIP, provisioner)
	if err != nil {
		logger.Fatalf("failed to initialize router registry: %v", err)
	}

	bootCtx, bootCancel := context.WithTimeout(context.Background(), 15*time.Second)
	if err := store.SyncProvisioner(bootCtx); err != nil {
		logger.Printf("WARNING: initial peer provisioner sync returned error: %v", err)
	}
	bootCancel()

	winboxMgr := winbox.NewManager(cfg.WinboxPublicHost, cfg.WinboxPortMin, cfg.WinboxPortMax, nil)

	srv := gateway.NewServer(gateway.Dependencies{
		Config:      cfg,
		Verifier:    verifier,
		Entitlement: entChecker,
		Registry:    store,
		Firestore:   fsClient,
		Winbox:      winboxMgr,
		Logger:      logger,
	})

	httpServer := &http.Server{
		Addr:              cfg.ListenAddr,
		Handler:           srv,
		ReadHeaderTimeout: 10 * time.Second,
	}

	errCh := make(chan error, 1)
	go func() {
		logger.Printf("listening on %s (project=%s, pairedRouters=%d, maxKbps=%d)",
			cfg.ListenAddr, cfg.FirebaseProjectID, store.Count(), cfg.SessionMaxKbps)
		errCh <- httpServer.ListenAndServe()
	}()

	sigCh := make(chan os.Signal, 1)
	signal.Notify(sigCh, syscall.SIGINT, syscall.SIGTERM)

	select {
	case sig := <-sigCh:
		logger.Printf("received signal %s; shutting down gracefully...", sig)
		srv.CloseAllTunnels()
		shutCtx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
		_ = httpServer.Shutdown(shutCtx)
		cancel()
	case err := <-errCh:
		if err != nil && err != http.ErrServerClosed {
			logger.Fatalf("http server error: %v", err)
		}
	}
}
