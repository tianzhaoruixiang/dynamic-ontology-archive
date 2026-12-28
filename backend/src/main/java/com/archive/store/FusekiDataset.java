package com.archive.store;

import org.apache.jena.query.Dataset;
import org.apache.jena.query.DatasetFactory;
import org.apache.jena.query.ReadWrite;
import org.apache.jena.query.TxnType;
import org.apache.jena.rdf.model.Model;
import org.apache.jena.rdf.model.ModelFactory;
import org.apache.jena.rdf.model.Resource;
import org.apache.jena.rdfconnection.RDFConnection;
import org.apache.jena.rdfconnection.RDFConnectionFuseki;
import org.apache.jena.shared.Lock;
import org.apache.jena.sparql.core.DatasetGraph;
import org.apache.jena.sparql.core.Transactional;
import org.apache.jena.sparql.util.Context;
import org.apache.jena.sys.JenaSystem;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.locks.ReentrantLock;

final class FusekiDataset implements Dataset {
    private final String datasetUrl;
    private final RDFConnection connection;
    private final Object monitor = new Object();
    private final ReentrantLock txnLock = new ReentrantLock();
    private final ThreadLocal<TxnState> localTxn = new ThreadLocal<>();
    private final ThreadLocal<List<String>> scopedGraphs = new ThreadLocal<>();
    private boolean closed;
    private final List<Dataset> detachedSnapshots = new ArrayList<>();

    private FusekiDataset(String datasetUrl, RDFConnection connection) {
        this.datasetUrl = datasetUrl;
        this.connection = connection;
    }

    static FusekiDataset connect(String datasetUrl) {
        if (datasetUrl == null || datasetUrl.isBlank()) {
            throw new IllegalArgumentException("fuseki url is required");
        }
        JenaSystem.init();
        ping(datasetUrl);
        try {
            RDFConnection connection = RDFConnectionFuseki.connect(datasetUrl);
            FusekiDataset dataset = new FusekiDataset(datasetUrl, connection);
            dataset.pingDataset();
            return dataset;
        } catch (RuntimeException ex) {
            throw new IllegalStateException("failed to connect to Fuseki at " + datasetUrl + ": " + ex.getMessage(), ex);
        }
    }

    static void ping(String datasetUrl) {
        URI dataset = URI.create(datasetUrl);
        if (dataset.getScheme() == null || dataset.getAuthority() == null) {
            throw new IllegalArgumentException("invalid fuseki url: " + datasetUrl);
        }
        String pingUrl = dataset.getScheme() + "://" + dataset.getAuthority() + "/$/ping";
        HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
        HttpRequest request = HttpRequest.newBuilder(URI.create(pingUrl))
            .timeout(Duration.ofSeconds(5))
            .GET()
            .build();
        try {
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new IllegalStateException("Fuseki ping failed with HTTP " + response.statusCode());
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Fuseki is unavailable at " + pingUrl, ex);
        } catch (Exception ex) {
            throw new IllegalStateException("Fuseki is unavailable at " + pingUrl + ": " + ex.getMessage(), ex);
        }
    }

    String datasetUrl() {
        return datasetUrl;
    }

    boolean isEmptyStore() {
        synchronized (monitor) {
            ensureOpen();
            Dataset snapshot = fetchSnapshot();
            boolean empty = snapshot.getDefaultModel().isEmpty();
            if (empty) {
                empty = !snapshot.listNames().hasNext();
            }
            snapshot.close();
            return empty;
        }
    }

    void replaceWith(Dataset source) {
        txnLock.lock();
        try {
            synchronized (monitor) {
                ensureOpen();
                Dataset copy = copyOf(source);
                try {
                    connection.putDataset(copy);
                } finally {
                    copy.close();
                }
            }
        } finally {
            txnLock.unlock();
        }
    }

    /** 只作用于少数具名图的读写，避免每次搬运整个数据集。 */
    static void scoped(Dataset dataset, java.util.Collection<String> graphs, boolean write, Runnable action) {
        if (dataset instanceof FusekiDataset fuseki && !graphs.isEmpty() && (!write || graphs.size() == 1)) {
            fuseki.scopedGraphs.set(List.copyOf(graphs));
            try {
                if (write) {
                    fuseki.executeWrite(action::run);
                } else {
                    fuseki.executeRead(action::run);
                }
            } finally {
                fuseki.scopedGraphs.remove();
            }
            return;
        }
        if (write) {
            dataset.executeWrite(action::run);
        } else {
            dataset.executeRead(action::run);
        }
    }

    private Dataset fetchGraphs(List<String> graphs) {
        Dataset snapshot = DatasetFactory.createTxnMem();
        if (graphs.size() == 1) {
            String name = graphs.get(0);
            Model model;
            try {
                model = connection.fetch(name);
            } catch (org.apache.jena.atlas.web.HttpException ex) {
                if (ex.getStatusCode() != 404) {
                    snapshot.close();
                    throw ex;
                }
                model = ModelFactory.createDefaultModel();
            }
            Model copy = model;
            snapshot.executeWrite(() -> snapshot.getNamedModel(name).add(copy));
            return snapshot;
        }
        try {
            for (int start = 0; start < graphs.size(); start += 200) {
                StringBuilder values = new StringBuilder();
                for (String graph : graphs.subList(start, Math.min(graphs.size(), start + 200))) {
                    values.append('<').append(graph).append("> ");
                }
                String query = "CONSTRUCT { GRAPH ?g { ?s ?p ?o } } WHERE { VALUES ?g { " + values
                    + "} GRAPH ?g { ?s ?p ?o } }";
                try (org.apache.jena.query.QueryExecution execution = connection.newQuery().query(query).build()) {
                    Dataset result = execution.execConstructDataset();
                    snapshot.executeWrite(() -> result.asDatasetGraph().find()
                        .forEachRemaining(snapshot.asDatasetGraph()::add));
                    result.close();
                }
            }
        } catch (RuntimeException ex) {
            snapshot.close();
            throw ex;
        }
        return snapshot;
    }

    private void pingDataset() {
        connection.queryAsk("ASK { }");
    }

    private Dataset fetchSnapshot() {
        Dataset remote = connection.fetchDataset();
        try {
            return copyOf(remote);
        } finally {
            remote.close();
        }
    }

    private static Dataset copyOf(Dataset source) {
        Dataset copy = DatasetFactory.createTxnMem();
        copy.executeWrite(() -> {
            source.listNames().forEachRemaining(name -> {
                Model model = ModelFactory.createDefaultModel();
                model.add(source.getNamedModel(name));
                copy.addNamedModel(name, model);
            });
            copy.getDefaultModel().add(source.getDefaultModel());
        });
        return copy;
    }

    private TxnState currentTxn() {
        return localTxn.get();
    }

    private Dataset active() {
        ensureOpen();
        TxnState txn = currentTxn();
        if (txn != null) {
            return txn.working;
        }
        Dataset snapshot = fetchSnapshot();
        synchronized (monitor) {
            detachedSnapshots.add(snapshot);
        }
        return snapshot;
    }

    private Model detached(Model source) {
        Model copy = ModelFactory.createDefaultModel();
        copy.add(source);
        return copy;
    }

    private Dataset activeForWrite() {
        ensureOpen();
        TxnState txn = currentTxn();
        if (txn == null || txn.mode != ReadWrite.WRITE) {
            throw new IllegalStateException("Fuseki dataset write requires an active write transaction");
        }
        return txn.working;
    }

    private void ensureOpen() {
        if (closed) {
            throw new IllegalStateException("Fuseki dataset is closed");
        }
    }

    @Override
    public Model getDefaultModel() {
        synchronized (monitor) {
            Model model = active().getDefaultModel();
            return currentTxn() != null ? model : detached(model);
        }
    }

    @Override
    public Model getUnionModel() {
        synchronized (monitor) {
            Model model = active().getUnionModel();
            return currentTxn() != null ? model : detached(model);
        }
    }

    @Override
    public Dataset setDefaultModel(Model model) {
        synchronized (monitor) {
            activeForWrite().setDefaultModel(model);
            return this;
        }
    }

    @Override
    public Model getNamedModel(String uri) {
        synchronized (monitor) {
            Model model = active().getNamedModel(uri);
            return currentTxn() != null ? model : detached(model);
        }
    }

    @Override
    public Model getNamedModel(Resource uri) {
        return getNamedModel(uri.getURI());
    }

    @Override
    public boolean containsNamedModel(String uri) {
        synchronized (monitor) {
            return active().containsNamedModel(uri);
        }
    }

    @Override
    public boolean containsNamedModel(Resource uri) {
        return containsNamedModel(uri.getURI());
    }

    @Override
    public Dataset addNamedModel(String uri, Model model) {
        synchronized (monitor) {
            activeForWrite().addNamedModel(uri, model);
            return this;
        }
    }

    @Override
    public Dataset addNamedModel(Resource uri, Model model) {
        return addNamedModel(uri.getURI(), model);
    }

    @Override
    public Dataset removeNamedModel(String uri) {
        synchronized (monitor) {
            activeForWrite().removeNamedModel(uri);
            return this;
        }
    }

    @Override
    public Dataset removeNamedModel(Resource uri) {
        return removeNamedModel(uri.getURI());
    }

    @Override
    public Dataset replaceNamedModel(String uri, Model model) {
        synchronized (monitor) {
            activeForWrite().replaceNamedModel(uri, model);
            return this;
        }
    }

    @Override
    public Dataset replaceNamedModel(Resource uri, Model model) {
        return replaceNamedModel(uri.getURI(), model);
    }

    @Override
    public Iterator<String> listNames() {
        synchronized (monitor) {
            List<String> names = new ArrayList<>();
            active().listNames().forEachRemaining(names::add);
            return names.iterator();
        }
    }

    @Override
    public Iterator<Resource> listModelNames() {
        synchronized (monitor) {
            List<Resource> names = new ArrayList<>();
            active().listModelNames().forEachRemaining(names::add);
            return names.iterator();
        }
    }

    @Override
    public Lock getLock() {
        synchronized (monitor) {
            return active().getLock();
        }
    }

    @Override
    public Context getContext() {
        synchronized (monitor) {
            return active().getContext();
        }
    }

    @Override
    public boolean supportsTransactions() {
        return true;
    }

    @Override
    public boolean supportsTransactionAbort() {
        return true;
    }

    @Override
    public void begin(TxnType type) {
        begin(TxnType.initial(type) == ReadWrite.WRITE ? ReadWrite.WRITE : ReadWrite.READ);
        TxnState txn = currentTxn();
        if (txn != null) {
            txn.type = type;
        }
    }

    @Override
    public void begin(ReadWrite readWrite) {
        ensureOpen();
        if (currentTxn() != null) {
            throw new IllegalStateException("Fuseki dataset transaction already active");
        }
        txnLock.lock();
        try {
            synchronized (monitor) {
                TxnState txn = new TxnState();
                txn.scope = scopedGraphs.get();
                txn.working = txn.scope == null ? fetchSnapshot() : fetchGraphs(txn.scope);
                txn.mode = readWrite;
                txn.type = TxnType.convert(readWrite);
                txn.working.begin(readWrite);
                localTxn.set(txn);
            }
        } catch (RuntimeException ex) {
            txnLock.unlock();
            throw ex;
        }
    }

    @Override
    public boolean promote(Transactional.Promote promote) {
        TxnState txn = currentTxn();
        if (txn == null) {
            throw new IllegalStateException("no Fuseki dataset transaction to promote");
        }
        boolean promoted = txn.working.promote(promote);
        if (promoted) {
            txn.mode = ReadWrite.WRITE;
            txn.type = TxnType.WRITE;
        }
        return promoted;
    }

    @Override
    public ReadWrite transactionMode() {
        TxnState txn = currentTxn();
        return txn == null ? null : txn.mode;
    }

    @Override
    public TxnType transactionType() {
        TxnState txn = currentTxn();
        return txn == null ? null : txn.type;
    }

    @Override
    public void commit() {
        TxnState txn = currentTxn();
        if (txn == null) {
            throw new IllegalStateException("no Fuseki dataset transaction to commit");
        }
        synchronized (monitor) {
            ensureOpen();
            if (txn.mode == ReadWrite.WRITE && txn.scope != null) {
                String name = txn.scope.get(0);
                if (txn.working.containsNamedModel(name) && !txn.working.getNamedModel(name).isEmpty()) {
                    connection.put(name, txn.working.getNamedModel(name));
                } else {
                    connection.delete(name);
                }
            } else if (txn.mode == ReadWrite.WRITE) {
                connection.putDataset(txn.working);
            }
            txn.working.commit();
        }
    }

    @Override
    public void abort() {
        TxnState txn = currentTxn();
        if (txn != null) {
            try {
                txn.working.abort();
            } catch (RuntimeException ignored) {
                // Working copy is discarded in end().
            }
        }
    }

    @Override
    public boolean isInTransaction() {
        return currentTxn() != null;
    }

    @Override
    public void end() {
        TxnState txn = currentTxn();
        if (txn == null) {
            return;
        }
        try {
            if (txn.working.isInTransaction()) {
                txn.working.end();
            }
        } finally {
            txn.working.close();
            localTxn.remove();
            if (txnLock.isHeldByCurrentThread()) {
                txnLock.unlock();
            }
        }
    }

    @Override
    public DatasetGraph asDatasetGraph() {
        synchronized (monitor) {
            return active().asDatasetGraph();
        }
    }

    @Override
    public void close() {
        txnLock.lock();
        try {
            synchronized (monitor) {
                if (closed) {
                    return;
                }
                closed = true;
                TxnState txn = currentTxn();
                if (txn != null) {
                    txn.working.close();
                    localTxn.remove();
                }
                for (Dataset snapshot : detachedSnapshots) {
                    snapshot.close();
                }
                detachedSnapshots.clear();
                connection.close();
            }
        } finally {
            txnLock.unlock();
        }
    }

    @Override
    public boolean isEmpty() {
        synchronized (monitor) {
            TxnState txn = currentTxn();
            Dataset snapshot = txn != null ? txn.working : fetchSnapshot();
            boolean empty = snapshot.isEmpty();
            if (txn == null) {
                snapshot.close();
            }
            return empty;
        }
    }

    private static final class TxnState {
        private Dataset working;
        private List<String> scope;
        private ReadWrite mode;
        private TxnType type;
    }
}
