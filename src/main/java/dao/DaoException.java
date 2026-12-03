package dao;

public class DaoException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    public DaoException(String message, Throwable cause) {
        super(message, cause);
    }

    public boolean isDuplicate() {
        Throwable c = getCause();
        return c instanceof java.sql.SQLException e && (e.getErrorCode() == 1062 || "23000".equals(e.getSQLState()));
    }
}
