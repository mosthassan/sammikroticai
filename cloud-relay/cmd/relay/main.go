package main

import (
	"bufio"
	"context"
	"fmt"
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
	"sammikrotik/cloud-relay/internal/fcm"
	"sammikrotik/cloud-relay/internal/firestore"
	"sammikrotik/cloud-relay/internal/gateway"
	"sammikrotik/cloud-relay/internal/ops"
	"sammikrotik/cloud-relay/internal/registry"
	"sammikrotik/cloud-relay/internal/watchdog"
	"sammikrotik/cloud-relay/internal/winbox"
)

func runHashPasswordCLI() {
	raw := strings.TrimSpace(os.Getenv("OPS_NEW_PASSWORD"))
	if raw == "" {
		fmt.Fprint(os.Stderr, "Enter Ops dashboard password: ")
		scanner := bufio.NewScanner(os.Stdin)
		if scanner.Scan() {
			raw = strings.TrimSpace(scanner.Text())
		}
		if err := scanner.Err(); err != nil {
			fmt.Fprintf(os.Stderr, "failed to read password: %v\n", err)
			os.Exit(1)
		}
	}
	if len(raw) < 8 {
		fmt.Fprintln(os.Stderr, "ERROR: password must be at least 8 characters long")
		os.Exit(1)
	}
	hash, err := ops.HashPassword(raw)
	if err != nil {
		fmt.Fprintf(os.Stderr, "failed to hash password: %v\n", err)
		os.Exit(1)
	}
	fmt.Printf("OPS_ADMIN_PASSWORD_HASH=%s\n", hash)
}

func main() {
	if len(os.Args) > 1 && (os.Args[1] == "--hash-password" || os.Args[1] == "-hash-password") {
		runHashPasswordCLI()
		return
	}

	logger := log.New(os.Stdout, "[sam-relay] ", log.LstdFlags|log.LUTC)
	cfg := config.LoadFromEnv()

	var saAuth *auth.GoogleServiceAccountAuth
	var fsClient firestore.Store
	var userLookup firestore.UserLookup
	var wdStore firestore.WatchdogStore
	var fcmPusher fcm.Pusher
	if strings.TrimSpace(cfg.FirebaseServiceAccountFile) != "" || strings.TrimSpace(cfg.FirebaseServiceAccountJSON) != "" {
		loaded, err := auth.LoadServiceAccountAuth(cfg.FirebaseServiceAccountFile, cfg.FirebaseServiceAccountJSON)
		if err != nil {
			logger.Fatalf("failed to load Firebase service account: %v", err)
		}
		saAuth = loaded
		if cfg.FirebaseProjectID == "" {
			cfg.FirebaseProjectID = loaded.ProjectID()
		}
		concreteFS := firestore.NewClient(saAuth)
		fsClient = concreteFS
		userLookup = concreteFS
		wdStore = concreteFS
		fcmPusher = fcm.NewSender(saAuth)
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

	var wdCipher *watchdog.CredentialCipher
	if strings.TrimSpace(cfg.WatchdogMasterKeyBase64) != "" {
		ciph, cErr := watchdog.NewCredentialCipher(cfg.WatchdogMasterKeyBase64)
		if cErr != nil {
			logger.Fatalf("invalid WATCHDOG_MASTER_KEY_BASE64: %v", cErr)
		}
		wdCipher = ciph
	} else if cfg.WatchdogEnabled {
		logger.Println("WARNING: WATCHDOG_MASTER_KEY_BASE64 not set; Cloud Watchdog Tier 2 read-only ROS credentials storage disabled (Tier 1 RTT probing remains available).")
	}

	var srv *gateway.Server
	var wdScheduler *watchdog.Scheduler
	if cfg.WatchdogEnabled {
		sched, sErr := watchdog.NewScheduler(watchdog.SchedulerDeps{
			StateFile:     cfg.WatchdogStateFile,
			Interval:      cfg.WatchdogInterval,
			Cipher:        wdCipher,
			Registry:      store,
			Entitlement:   entChecker,
			WatchdogStore: wdStore,
			FCMPusher:     fcmPusher,
			HasActiveSession: func(routerID string) bool {
				return srv != nil && srv.HasActiveSessionForRouter(routerID)
			},
			Logger: logger,
		})
		if sErr != nil {
			logger.Fatalf("failed to initialize cloud watchdog scheduler: %v", sErr)
		}
		wdScheduler = sched
	}

	var opsHandler *ops.Handler
	if cfg.OpsDashboardEnabled {
		if strings.TrimSpace(cfg.OpsAdminPasswordHash) == "" {
			logger.Println("WARNING: OPS_DASHBOARD_ENABLED=true but OPS_ADMIN_PASSWORD_HASH is empty; ops dashboard remains disabled (fail-closed).")
		} else {
			oh, oErr := ops.NewHandler(ops.Dependencies{
				Config:   cfg,
				Registry: store,
				Winbox:   winboxMgr,
				HasActiveWS: func(routerID string) bool {
					return srv != nil && srv.HasActiveSessionForRouter(routerID)
				},
				ActiveTunnelCount: func() int64 {
					if srv == nil {
						return 0
					}
					return srv.ActiveTunnelCount()
				},
				Logger: logger,
			})
			if oErr != nil {
				logger.Fatalf("failed to initialize ops dashboard: %v", oErr)
			}
			opsHandler = oh
		}
	}

	var opsHTTPHandler http.Handler
	if opsHandler != nil {
		opsHTTPHandler = opsHandler
	}

	srv = gateway.NewServer(gateway.Dependencies{
		Config:      cfg,
		Verifier:    verifier,
		Entitlement: entChecker,
		Registry:    store,
		Firestore:   fsClient,
		UserLookup:  userLookup,
		Winbox:      winboxMgr,
		Watchdog:    wdScheduler,
		OpsHandler:  opsHTTPHandler,
		Logger:      logger,
	})

	wdCtx, wdCancel := context.WithCancel(context.Background())
	if wdScheduler != nil {
		go wdScheduler.Start(wdCtx)
		logger.Printf("cloud watchdog 24/7 scheduler active (interval=%s, state=%s)", cfg.WatchdogInterval, cfg.WatchdogStateFile)
	}
	if opsHandler != nil {
		go opsHandler.StartBackgroundLoop(wdCtx)
		logger.Printf("ops web dashboard enabled at /ops (user=%s, probeInterval=%s)", cfg.OpsAdminUsername, cfg.OpsProbeInterval)
	}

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
		wdCancel()
		srv.CloseAllTunnels()
		shutCtx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
		_ = httpServer.Shutdown(shutCtx)
		cancel()
	case err := <-errCh:
		wdCancel()
		if err != nil && err != http.ErrServerClosed {
			logger.Fatalf("http server error: %v", err)
		}
	}
}
