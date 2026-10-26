package sune.app.mediadown.index.extract;

import java.net.URI;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import org.apache.jena.query.QueryExecution;
import org.apache.jena.query.QuerySolution;
import org.apache.jena.update.UpdateExecution;
import org.apache.jena.update.UpdateExecutionFactory;
import org.apache.jena.update.UpdateFactory;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import com.github.ledsoft.jopa.spring.transaction.DelegatingEntityManager;

import cz.cvut.kbss.jopa.model.EntityManager;
import cz.cvut.kbss.jopa.model.EntityManagerImpl;
import cz.cvut.kbss.jopa.model.LoadState;
import cz.cvut.kbss.jopa.model.descriptors.EntityDescriptor;
import cz.cvut.kbss.jopa.model.metamodel.EntityType;
import cz.cvut.kbss.jopa.model.metamodel.FieldSpecification;
import cz.cvut.kbss.jopa.sessions.AbstractUnitOfWork;
import sune.app.mediadown.index.entity.Changeable;
import sune.app.mediadown.index.entity.Entity;
import sune.app.mediadown.index.entity.Identifiable;
import sune.app.mediadown.index.entity.Types;
import sune.app.mediadown.index.util.CheckedRunnable;
import sune.app.mediadown.index.util.CheckedSupplier;
import sune.app.mediadown.index.util.Transactions;

@Component
public class ExtractionContext {

	private final Environment environment;
	private final EntityManager entityManager;
	private final Transactions transactions;

	// Real dataset changes only, refreshing the sync timestamp is not one
	private final AtomicInteger changeCount = new AtomicInteger();

	public ExtractionContext(
		Environment environment,
		EntityManager entityManager,
		Transactions transactions
	) {
		this.environment = environment;
		this.entityManager = entityManager;
		this.transactions = transactions;
	}
	
	public boolean canProcessEntity(Changeable entity) {
		return entity.isActive();
	}

	public boolean isChanged(Object entity, Object existing) {
		return !Objects.equals(entity, existing);
	}

	private <T extends Identifiable> void load(
		EntityManager em,
		AbstractUnitOfWork uow,
		T entity,
		Set<URI> loaded
	) {
		@SuppressWarnings("unchecked")
		EntityType<T> type = (EntityType<T>) em.getMetamodel().entity(entity.getClass());
		loaded.add(entity.getIdentifier());
		
		for(FieldSpecification<? super T, ?> spec : type.getFieldSpecifications()) {
			Object v = uow.loadEntityField(entity, spec);
			
			if(v instanceof Identifiable id && !loaded.contains(id.getIdentifier())) {
				load(em, uow, id, loaded);
			}
		}
	}
	
	private EntityManagerImpl entityManagerImpl() {
		return (EntityManagerImpl) ((DelegatingEntityManager) entityManager).getDelegate();
	}
	
	private AbstractUnitOfWork unitOfWork() {
		return (AbstractUnitOfWork) entityManagerImpl().getCurrentPersistenceContext();
	}
	
	private void load(Identifiable identifiable) {
		EntityManagerImpl em = entityManagerImpl();
		AbstractUnitOfWork uow = unitOfWork();
		
		if(!uow.isObjectManaged(identifiable) && uow.isLoaded(identifiable) != LoadState.LOADED) {
			detach(identifiable);
			identifiable = uow.readObject(identifiable.getClass(), identifiable.getIdentifier(), new EntityDescriptor());
		}
		
		Set<URI> loaded = new HashSet<>();
		load(em, uow, identifiable, loaded);
	}
	
	private <T> T find(Class<T> clazz, URI identifier) {
		return entityManager.find(clazz, identifier);
	}

	private <T> T mergeAndDetach(T object) {
		T merged = entityManager.merge(object);
		
		if(merged != object) {
			detach(object);
		}
		
		return merged;
	}
	
	public void detach(Object entity) {
		entityManager.detach(entity);
	}

	public Identifiable update(Identifiable object) {
		Identifiable existing;
		if((existing = find(object.getClass(), object.getIdentifier())) != null) {
			// Load the object fields so that all are actually set when calculating changes
			load(object);
			
			if(object == existing || isChanged(object, existing)) {
				// Update the object and detach the old one
				object = mergeAndDetach(object);
			} else {
				// Clean up since nothing is changed
				detach(existing);
			}
		} else {
			entityManager.persist(object);
			
			// Load the object fields so that all are actually set when calculating changes
			load(object);
		}
		
		return object;
	}

	public Entity update(Entity entity) {
		OffsetDateTime now = OffsetDateTime.now();
		Entity existing;
		if((existing = find(entity.getClass(), entity.getIdentifier())) != null) {
			// Load the object fields so that all are actually set when calculating changes
			load(entity);

			// Activity is not part of equals
			if(entity == existing || isChanged(entity, existing)
					|| entity.isActive() != existing.isActive()) {
				entity.setChangedDate(now);
				entity.setInaccessibleSince(null);
				// Update the object and detach the old one
				entity = mergeAndDetach(entity);
				changeCount.incrementAndGet();
			} else {
				boolean wasInaccessible = existing.getInaccessibleSince() != null;
				existing.setChangedDate(now);
				existing.setInaccessibleSince(null);
				entity = entityManager.merge(existing);

				if(wasInaccessible) {
					changeCount.incrementAndGet();
				}
			}
		} else {
			entity.setChangedDate(now);
			entityManager.persist(entity);
			changeCount.incrementAndGet();

			// Load the object fields so that all are actually set when calculating changes
			load(entity);
		}
		
		return entity;
	}

	public Identifiable doUpdate(Identifiable entity) throws Exception {
		return doTransaction(() -> update(entity));
	}

	public Entity doUpdate(Entity entity) throws Exception {
		return doTransaction(() -> update(entity));
	}

	public <T> T doTransaction(CheckedSupplier<T> action) throws Exception {
		return transactions.doTransaction(action);
	}

	public void doTransaction(CheckedRunnable action) throws Exception {
		transactions.doTransaction(action);
	}

	public void markInaccessible(Class<? extends Entity> clazz, URI identifier) throws Exception {
		doTransaction(() -> {
			Entity existing = find(clazz, identifier);

			if(existing == null || existing.getInaccessibleSince() != null) {
				return;
			}

			existing.setInaccessibleSince(OffsetDateTime.now());
			entityManager.merge(existing);
			changeCount.incrementAndGet();
		});
	}

	public void deactivate(Class<? extends Entity> clazz, URI identifier) throws Exception {
		doTransaction(() -> {
			Entity existing = find(clazz, identifier);

			if(existing == null || !existing.isActive()) {
				return;
			}

			existing.setIsActive(false);
			existing.setChangedDate(OffsetDateTime.now());
			entityManager.merge(existing);
			changeCount.incrementAndGet();
		});
	}

	public Map<URI, ProgramState> programStates(String typeIri, String source) {
		String prefix = Types.PREFIX_MDI + "properties/";
		String query = """
		SELECT ?uri ?updated ?active
		WHERE {
			?uri a <%1$s> ;
			     <%2$ssource> "%3$s" .
			OPTIONAL { ?uri <%2$schangedDate> ?updated }
			OPTIONAL { ?uri <%2$sactive> ?active }
		}
		""".formatted(typeIri, prefix, source.replace("\\", "\\\\").replace("\"", "\\\""));

		Map<URI, ProgramState> states = new HashMap<>();

		try(QueryExecution execution = QueryExecution.service(
				String.format("%s/sparql", environment.getProperty("APP_DB_URI"))
			).query(query).build()) {
			var results = execution.execSelect();

			while(results.hasNext()) {
				QuerySolution row = results.next();

				OffsetDateTime updated = row.contains("updated")
					? OffsetDateTime.parse(row.getLiteral("updated").getLexicalForm())
					: null;
				boolean active = !row.contains("active")
					|| Boolean.parseBoolean(row.getLiteral("active").getLexicalForm());

				states.put(URI.create(row.getResource("uri").getURI()), new ProgramState(updated, active));
			}
		}

		return states;
	}

	public int changeCount() {
		return changeCount.get();
	}

	public void resetChangeCount() {
		changeCount.set(0);
	}

	public void runUpdateQuery(String query) {
		UpdateExecution execution = UpdateExecutionFactory.createRemote(
			UpdateFactory.create(query),
			String.format("%s/update", environment.getProperty("APP_DB_URI"))
		);
		
		execution.execute();
	}

	public EntityManager entityManager() {
		return entityManager;
	}
}
