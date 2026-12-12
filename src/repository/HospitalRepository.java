package repository;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;

/**
 * Reusable generic repository contract for MediCare persistent entities.
 *
 * <p>Provides type-safe CRUD operations using Java generics, {@link List},
 * and {@link Optional} so DAO implementations across modules share a consistent
 * persistence abstraction without raw types or unsafe casting.</p>
 *
 * @param <T> domain entity type managed by this repository
 */
public interface HospitalRepository<T> {

    /**
     * Persists a new entity in the underlying storage.
     *
     * @param entity domain entity to save
     * @return {@code true} if the entity was saved successfully
     */
    boolean save(T entity);

    /**
     * Retrieves all stored entities of type {@code T}.
     *
     * @return list of entities (empty list if none exist)
     */
    List<T> findAll();

    /**
     * Finds a single entity by its unique integer identifier.
     *
     * @param id primary key identifier
     * @return {@link Optional} containing the entity if found, otherwise {@link Optional#empty()}
     */
    Optional<T> findById(int id);

    /**
     * Updates an existing entity in the underlying storage.
     *
     * @param entity updated entity
     * @return {@code true} if an existing record was updated
     */
    boolean update(T entity);

    /**
     * Deletes an entity by its unique integer identifier.
     *
     * @param id primary key identifier
     * @return {@code true} if an existing record was removed
     */
    boolean delete(int id);

    /**
     * Checks whether an entity with the specified identifier exists.
     *
     * @param id primary key identifier
     * @return {@code true} if found
     */
    default boolean existsById(int id) {
        return findById(id).isPresent();
    }

    /**
     * Counts all entities managed by this repository.
     *
     * @return total entity count
     */
    default long count() {
        return findAll().size();
    }

    /**
     * Type-safe generic utility method for filtering any entity collection
     * using a supplied {@link Predicate}.
     *
     * @param items     source collection
     * @param predicate filter condition
     * @param <E>       element type
     * @return immutable-safe {@link List} containing matching elements
     */
    static <E> List<E> filterBy(List<E> items, Predicate<? super E> predicate) {
        if (items == null || predicate == null) {
            return Collections.emptyList();
        }
        List<E> matches = new ArrayList<>();
        for (E item : items) {
            if (item != null && predicate.test(item)) {
                matches.add(item);
            }
        }
        return matches;
    }
}
