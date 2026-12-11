package changetheworld;

import burp.api.montoya.MontoyaApi;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.swing.SwingUtilities;

/** One bounded I/O queue; shutdown cancels queued work and stops the UI timer. */
public final class Workspace implements AutoCloseable {
  public final MontoyaApi api;
  public final RuleEngine engine;
  public final Router router;
  public final Diagnostics diagnostics;
  private final ProjectStore store;
  private final ThreadPoolExecutor io =
      new ThreadPoolExecutor(
          1,
          1,
          0,
          TimeUnit.MILLISECONDS,
          new ArrayBlockingQueue<>(16),
          r -> {
            Thread t = new Thread(r, "ChangeTheWorld-IO");
            t.setDaemon(true);
            return t;
          });
  private final AtomicBoolean closed = new AtomicBoolean();
  private final AtomicBoolean saveRequested = new AtomicBoolean();
  private final AtomicBoolean routerSaveRequested = new AtomicBoolean();
  private final Object activationLock = new Object();
  private volatile MainPanel panel;

  public Workspace(MontoyaApi api) {
    this(api, api.scope()::isInScope);
  }

  public Workspace(MontoyaApi api, Predicate<String> inScope) {
    this.api = api;
    diagnostics = new Diagnostics(api.logging());
    engine =
        new RuleEngine(
            inScope,
            (rule, reason) ->
                diagnostics.message(reason + " while matching rule " + rule.id(), true));
    router = new Router(inScope);
    ProjectStore candidate = null;
    try {
      candidate = new ProjectStore(api.persistence().extensionData());
    } catch (RuntimeException e) {
      diagnostics.message(
          "Project persistence unavailable; session only. Export JSON before unloading.", true);
    }
    store = candidate;
  }

  public boolean isClosed() {
    return closed.get();
  }

  public void start() {
    background(
        () -> {
          if (store != null)
            try {
              engine.update(store.load());
            } catch (RuntimeException e) {
              engine.update(
                  new Configuration(
                      Configuration.SCHEMA_VERSION, false, false, java.util.List.of()));
              diagnostics.message(
                  "Saved configuration could not be loaded; engine disabled. Existing data retained"
                      + " until an explicit save.",
                  true);
            }
          if (store != null)
            try {
              router.update(store.loadRouter());
            } catch (RuntimeException e) {
              router.update(Router.Config.empty().with(false, "", java.util.Map.of(), null));
              diagnostics.message(
                  "Saved router configuration could not be loaded; router disabled. Existing data"
                      + " retained until an explicit save.",
                  true);
            }
          onEdt(
              () -> {
                panel = new MainPanel(this);
                var tabs = new javax.swing.JTabbedPane();
                tabs.addTab("Mock", panel);
                RouterPanel routes = new RouterPanel(this);
                tabs.addTab("Router", routes);
                api.userInterface().applyThemeToComponent(tabs);
                panel.applyEditorTheme();
                api.userInterface().registerSuiteTab("ChangeTheWorld", tabs);
                api.userInterface().registerContextMenuItemsProvider(new TrafficMenu(this, panel, routes));
              });
        });
  }

  public void update(Configuration config) {
    synchronized (activationLock) {
      if (closed.get()) return;
      saveRequested.set(true);
      engine.update(config);
      diagnostics.retainRules(config.rules());
    }
    background(
        () -> {
          if (store != null)
            try {
              store.save(config);
            } catch (RuntimeException e) {
              diagnostics.message(
                  "Project save failed; configuration remains active in memory. Export JSON for"
                      + " backup.",
                  true);
            }
          if (config.debug())
            diagnostics.message(
                "Configuration activated: rules="
                    + config.rules().size()
                    + " engine="
                    + config.enabled(),
                false);
        });
  }

  /** Activates a router configuration now and saves it in the project off the EDT. */
  public void updateRouter(Router.Config config) {
    synchronized (activationLock) {
      if (closed.get()) return;
      routerSaveRequested.set(true);
      router.update(config);
    }
    background(
        () -> {
          if (store != null)
            try {
              store.saveRouter(config);
            } catch (RuntimeException e) {
              diagnostics.message(
                  "Router save failed; routes remain active in memory for this session.", true);
            }
        });
  }

  public void apply(
      Supplier<Configuration> build,
      Consumer<Configuration> onEdtSuccess,
      Consumer<String> onEdtError) {
    if (closed.get()) return;
    try {
      io.execute(
          () -> {
            if (closed.get()) return;
            try {
              Configuration config = build.get();
              synchronized (activationLock) {
                if (closed.get()) return;
                saveRequested.set(true);
                engine.update(config);
                diagnostics.retainRules(config.rules());
              }
              if (store != null)
                try {
                  store.save(config);
                } catch (RuntimeException e) {
                  diagnostics.message(
                      "Project save failed; configuration remains active in memory. Export JSON"
                          + " for backup.",
                      true);
                }
              if (config.debug())
                diagnostics.message(
                    "Configuration activated: rules="
                        + config.rules().size()
                        + " engine="
                        + config.enabled(),
                    false);
              onEdt(() -> onEdtSuccess.accept(config));
            } catch (RuntimeException | StackOverflowError e) {
              // Deeply nested regexes can overflow Pattern.compile; never leave the UI locked.
              String message = e.getMessage();
              onEdt(
                  () ->
                      onEdtError.accept(
                          message == null || message.isBlank()
                              ? e.getClass().getSimpleName()
                              : message));
            }
          });
    } catch (RejectedExecutionException e) {
      diagnostics.message("I/O queue full; operation not queued. Retry the action.", true);
      onEdt(() -> onEdtError.accept("I/O queue full. Retry the action."));
    }
  }

  public void background(Runnable task) {
    if (closed.get()) return;
    try {
      io.execute(
          () -> {
            if (!closed.get())
              try {
                task.run();
              } catch (Exception e) {
                diagnostics.message(
                    "Background operation failed (" + e.getClass().getSimpleName() + ")", true);
                onEdt(
                    () -> {
                      if (panel != null)
                        panel.error(
                            "Operation failed: "
                                + e.getClass().getSimpleName()
                                + ". Check file permissions and configuration.");
                    });
              }
          });
    } catch (RejectedExecutionException e) {
      diagnostics.message("I/O queue full; operation not queued. Retry the action.", true);
      onEdt(
          () -> {
            if (panel != null) panel.error("I/O queue full. Retry the action.");
          });
    }
  }

  public void onEdt(Runnable task) {
    SwingUtilities.invokeLater(
        () -> {
          if (!closed.get()) task.run();
        });
  }

  @Override
  public void close() {
    if (!closed.compareAndSet(false, true)) return;
    Configuration latest;
    Router.Config latestRouter;
    synchronized (activationLock) {
      latest = engine.configuration();
      latestRouter = router.config();
      router.update(Router.Config.empty().with(false, "", java.util.Map.of(), null));
      engine.update(
          new Configuration(
              Configuration.SCHEMA_VERSION, false, false, java.util.List.of()));
    }
    io.getQueue().clear();
    // Flush the latest explicit save instead of losing queued settings during a reload.
    if ((saveRequested.get() || routerSaveRequested.get()) && store != null)
      io.execute(
          () -> {
            try {
              if (saveRequested.get()) store.save(latest);
              if (routerSaveRequested.get()) store.saveRouter(latestRouter);
            } catch (RuntimeException e) {
              diagnostics.message(
                  "Final project save failed; retain a JSON backup before unloading.", true);
            }
          });
    io.shutdown();
    if (!SwingUtilities.isEventDispatchThread()) {
      try {
        if (!io.awaitTermination(2, TimeUnit.SECONDS)) io.shutdownNow();
      } catch (InterruptedException e) {
        io.shutdownNow();
        Thread.currentThread().interrupt();
      }
    }
    SwingUtilities.invokeLater(
        () -> {
          if (panel != null) panel.close();
        });
  }
}
