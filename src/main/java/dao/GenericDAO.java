package dao;

import java.util.List;
import java.util.Optional;

/**
 * CRUD contract implemented by every DAO.
 *
 * @param <T>  entity (JavaBean)
 * @param <ID> primary key type
 */
public interface GenericDAO<T, ID> {

    Optional<T> findById(ID id);

    List<T> findAll();

    T insert(T entity);

    boolean update(T entity);

    boolean delete(ID id);
}
