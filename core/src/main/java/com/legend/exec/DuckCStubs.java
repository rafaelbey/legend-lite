package com.legend.exec;

/** THE SPIKE (step 8a, never merged): every java.sql method the C session's facade does not implement, each refusing by
 *  name (generated from javap; no reflection, no proxy). */
final class DuckCStubs {

    static final String NOPE = "the DuckDB C session (the 8a spike) has no ";

    private DuckCStubs() {
    }

    abstract static class StubConnection implements java.sql.Connection {
        public java.sql.Statement createStatement() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Connection.createStatement"); }
        public java.sql.PreparedStatement prepareStatement(java.lang.String a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Connection.prepareStatement"); }
        public java.sql.CallableStatement prepareCall(java.lang.String a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Connection.prepareCall"); }
        public java.lang.String nativeSQL(java.lang.String a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Connection.nativeSQL"); }
        public void setAutoCommit(boolean a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Connection.setAutoCommit"); }
        public boolean getAutoCommit() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Connection.getAutoCommit"); }
        public void commit() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Connection.commit"); }
        public void rollback() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Connection.rollback"); }
        public void close() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Connection.close"); }
        public boolean isClosed() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Connection.isClosed"); }
        public java.sql.DatabaseMetaData getMetaData() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Connection.getMetaData"); }
        public void setReadOnly(boolean a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Connection.setReadOnly"); }
        public boolean isReadOnly() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Connection.isReadOnly"); }
        public void setCatalog(java.lang.String a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Connection.setCatalog"); }
        public java.lang.String getCatalog() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Connection.getCatalog"); }
        public void setTransactionIsolation(int a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Connection.setTransactionIsolation"); }
        public int getTransactionIsolation() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Connection.getTransactionIsolation"); }
        public java.sql.SQLWarning getWarnings() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Connection.getWarnings"); }
        public void clearWarnings() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Connection.clearWarnings"); }
        public java.sql.Statement createStatement(int a0, int a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Connection.createStatement"); }
        public java.sql.PreparedStatement prepareStatement(java.lang.String a0, int a1, int a2) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Connection.prepareStatement"); }
        public java.sql.CallableStatement prepareCall(java.lang.String a0, int a1, int a2) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Connection.prepareCall"); }
        public java.util.Map<java.lang.String, java.lang.Class<?>> getTypeMap() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Connection.getTypeMap"); }
        public void setTypeMap(java.util.Map<java.lang.String, java.lang.Class<?>> a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Connection.setTypeMap"); }
        public void setHoldability(int a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Connection.setHoldability"); }
        public int getHoldability() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Connection.getHoldability"); }
        public java.sql.Savepoint setSavepoint() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Connection.setSavepoint"); }
        public java.sql.Savepoint setSavepoint(java.lang.String a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Connection.setSavepoint"); }
        public void rollback(java.sql.Savepoint a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Connection.rollback"); }
        public void releaseSavepoint(java.sql.Savepoint a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Connection.releaseSavepoint"); }
        public java.sql.Statement createStatement(int a0, int a1, int a2) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Connection.createStatement"); }
        public java.sql.PreparedStatement prepareStatement(java.lang.String a0, int a1, int a2, int a3) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Connection.prepareStatement"); }
        public java.sql.CallableStatement prepareCall(java.lang.String a0, int a1, int a2, int a3) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Connection.prepareCall"); }
        public java.sql.PreparedStatement prepareStatement(java.lang.String a0, int a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Connection.prepareStatement"); }
        public java.sql.PreparedStatement prepareStatement(java.lang.String a0, int[] a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Connection.prepareStatement"); }
        public java.sql.PreparedStatement prepareStatement(java.lang.String a0, java.lang.String[] a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Connection.prepareStatement"); }
        public java.sql.Clob createClob() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Connection.createClob"); }
        public java.sql.Blob createBlob() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Connection.createBlob"); }
        public java.sql.NClob createNClob() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Connection.createNClob"); }
        public java.sql.SQLXML createSQLXML() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Connection.createSQLXML"); }
        public boolean isValid(int a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Connection.isValid"); }
        public void setClientInfo(java.lang.String a0, java.lang.String a1) throws java.sql.SQLClientInfoException { throw new UnsupportedOperationException(NOPE + "Connection.setClientInfo"); }
        public void setClientInfo(java.util.Properties a0) throws java.sql.SQLClientInfoException { throw new UnsupportedOperationException(NOPE + "Connection.setClientInfo"); }
        public java.lang.String getClientInfo(java.lang.String a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Connection.getClientInfo"); }
        public java.util.Properties getClientInfo() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Connection.getClientInfo"); }
        public java.sql.Array createArrayOf(java.lang.String a0, java.lang.Object[] a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Connection.createArrayOf"); }
        public java.sql.Struct createStruct(java.lang.String a0, java.lang.Object[] a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Connection.createStruct"); }
        public void setSchema(java.lang.String a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Connection.setSchema"); }
        public java.lang.String getSchema() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Connection.getSchema"); }
        public void abort(java.util.concurrent.Executor a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Connection.abort"); }
        public void setNetworkTimeout(java.util.concurrent.Executor a0, int a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Connection.setNetworkTimeout"); }
        public int getNetworkTimeout() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Connection.getNetworkTimeout"); }
        public <T> T unwrap(java.lang.Class<T> a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Connection.unwrap"); }
        public boolean isWrapperFor(java.lang.Class<?> a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Connection.isWrapperFor"); }
    }

    abstract static class StubStatement implements java.sql.Statement {
        public java.sql.ResultSet executeQuery(java.lang.String a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Statement.executeQuery"); }
        public int executeUpdate(java.lang.String a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Statement.executeUpdate"); }
        public void close() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Statement.close"); }
        public int getMaxFieldSize() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Statement.getMaxFieldSize"); }
        public void setMaxFieldSize(int a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Statement.setMaxFieldSize"); }
        public int getMaxRows() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Statement.getMaxRows"); }
        public void setMaxRows(int a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Statement.setMaxRows"); }
        public void setEscapeProcessing(boolean a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Statement.setEscapeProcessing"); }
        public int getQueryTimeout() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Statement.getQueryTimeout"); }
        public void setQueryTimeout(int a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Statement.setQueryTimeout"); }
        public void cancel() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Statement.cancel"); }
        public java.sql.SQLWarning getWarnings() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Statement.getWarnings"); }
        public void clearWarnings() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Statement.clearWarnings"); }
        public void setCursorName(java.lang.String a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Statement.setCursorName"); }
        public boolean execute(java.lang.String a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Statement.execute"); }
        public java.sql.ResultSet getResultSet() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Statement.getResultSet"); }
        public int getUpdateCount() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Statement.getUpdateCount"); }
        public boolean getMoreResults() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Statement.getMoreResults"); }
        public void setFetchDirection(int a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Statement.setFetchDirection"); }
        public int getFetchDirection() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Statement.getFetchDirection"); }
        public void setFetchSize(int a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Statement.setFetchSize"); }
        public int getFetchSize() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Statement.getFetchSize"); }
        public int getResultSetConcurrency() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Statement.getResultSetConcurrency"); }
        public int getResultSetType() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Statement.getResultSetType"); }
        public void addBatch(java.lang.String a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Statement.addBatch"); }
        public void clearBatch() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Statement.clearBatch"); }
        public int[] executeBatch() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Statement.executeBatch"); }
        public java.sql.Connection getConnection() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Statement.getConnection"); }
        public boolean getMoreResults(int a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Statement.getMoreResults"); }
        public java.sql.ResultSet getGeneratedKeys() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Statement.getGeneratedKeys"); }
        public int executeUpdate(java.lang.String a0, int a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Statement.executeUpdate"); }
        public int executeUpdate(java.lang.String a0, int[] a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Statement.executeUpdate"); }
        public int executeUpdate(java.lang.String a0, java.lang.String[] a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Statement.executeUpdate"); }
        public boolean execute(java.lang.String a0, int a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Statement.execute"); }
        public boolean execute(java.lang.String a0, int[] a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Statement.execute"); }
        public boolean execute(java.lang.String a0, java.lang.String[] a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Statement.execute"); }
        public int getResultSetHoldability() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Statement.getResultSetHoldability"); }
        public boolean isClosed() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Statement.isClosed"); }
        public void setPoolable(boolean a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Statement.setPoolable"); }
        public boolean isPoolable() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Statement.isPoolable"); }
        public void closeOnCompletion() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Statement.closeOnCompletion"); }
        public boolean isCloseOnCompletion() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Statement.isCloseOnCompletion"); }
        public <T> T unwrap(java.lang.Class<T> a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Statement.unwrap"); }
        public boolean isWrapperFor(java.lang.Class<?> a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Statement.isWrapperFor"); }
    }

    abstract static class StubPreparedStatement implements java.sql.PreparedStatement {
        public java.sql.ResultSet executeQuery() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.executeQuery"); }
        public int executeUpdate() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.executeUpdate"); }
        public void setNull(int a0, int a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.setNull"); }
        public void setBoolean(int a0, boolean a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.setBoolean"); }
        public void setByte(int a0, byte a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.setByte"); }
        public void setShort(int a0, short a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.setShort"); }
        public void setInt(int a0, int a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.setInt"); }
        public void setLong(int a0, long a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.setLong"); }
        public void setFloat(int a0, float a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.setFloat"); }
        public void setDouble(int a0, double a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.setDouble"); }
        public void setBigDecimal(int a0, java.math.BigDecimal a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.setBigDecimal"); }
        public void setString(int a0, java.lang.String a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.setString"); }
        public void setBytes(int a0, byte[] a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.setBytes"); }
        public void setDate(int a0, java.sql.Date a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.setDate"); }
        public void setTime(int a0, java.sql.Time a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.setTime"); }
        public void setTimestamp(int a0, java.sql.Timestamp a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.setTimestamp"); }
        public void setAsciiStream(int a0, java.io.InputStream a1, int a2) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.setAsciiStream"); }
        public void setUnicodeStream(int a0, java.io.InputStream a1, int a2) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.setUnicodeStream"); }
        public void setBinaryStream(int a0, java.io.InputStream a1, int a2) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.setBinaryStream"); }
        public void clearParameters() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.clearParameters"); }
        public void setObject(int a0, java.lang.Object a1, int a2) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.setObject"); }
        public void setObject(int a0, java.lang.Object a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.setObject"); }
        public boolean execute() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.execute"); }
        public void addBatch() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.addBatch"); }
        public void setCharacterStream(int a0, java.io.Reader a1, int a2) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.setCharacterStream"); }
        public void setRef(int a0, java.sql.Ref a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.setRef"); }
        public void setBlob(int a0, java.sql.Blob a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.setBlob"); }
        public void setClob(int a0, java.sql.Clob a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.setClob"); }
        public void setArray(int a0, java.sql.Array a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.setArray"); }
        public java.sql.ResultSetMetaData getMetaData() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.getMetaData"); }
        public void setDate(int a0, java.sql.Date a1, java.util.Calendar a2) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.setDate"); }
        public void setTime(int a0, java.sql.Time a1, java.util.Calendar a2) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.setTime"); }
        public void setTimestamp(int a0, java.sql.Timestamp a1, java.util.Calendar a2) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.setTimestamp"); }
        public void setNull(int a0, int a1, java.lang.String a2) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.setNull"); }
        public void setURL(int a0, java.net.URL a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.setURL"); }
        public java.sql.ParameterMetaData getParameterMetaData() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.getParameterMetaData"); }
        public void setRowId(int a0, java.sql.RowId a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.setRowId"); }
        public void setNString(int a0, java.lang.String a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.setNString"); }
        public void setNCharacterStream(int a0, java.io.Reader a1, long a2) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.setNCharacterStream"); }
        public void setNClob(int a0, java.sql.NClob a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.setNClob"); }
        public void setClob(int a0, java.io.Reader a1, long a2) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.setClob"); }
        public void setBlob(int a0, java.io.InputStream a1, long a2) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.setBlob"); }
        public void setNClob(int a0, java.io.Reader a1, long a2) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.setNClob"); }
        public void setSQLXML(int a0, java.sql.SQLXML a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.setSQLXML"); }
        public void setObject(int a0, java.lang.Object a1, int a2, int a3) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.setObject"); }
        public void setAsciiStream(int a0, java.io.InputStream a1, long a2) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.setAsciiStream"); }
        public void setBinaryStream(int a0, java.io.InputStream a1, long a2) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.setBinaryStream"); }
        public void setCharacterStream(int a0, java.io.Reader a1, long a2) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.setCharacterStream"); }
        public void setAsciiStream(int a0, java.io.InputStream a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.setAsciiStream"); }
        public void setBinaryStream(int a0, java.io.InputStream a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.setBinaryStream"); }
        public void setCharacterStream(int a0, java.io.Reader a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.setCharacterStream"); }
        public void setNCharacterStream(int a0, java.io.Reader a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.setNCharacterStream"); }
        public void setClob(int a0, java.io.Reader a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.setClob"); }
        public void setBlob(int a0, java.io.InputStream a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.setBlob"); }
        public void setNClob(int a0, java.io.Reader a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.setNClob"); }
        public java.sql.ResultSet executeQuery(java.lang.String a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.executeQuery"); }
        public int executeUpdate(java.lang.String a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.executeUpdate"); }
        public void close() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.close"); }
        public int getMaxFieldSize() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.getMaxFieldSize"); }
        public void setMaxFieldSize(int a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.setMaxFieldSize"); }
        public int getMaxRows() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.getMaxRows"); }
        public void setMaxRows(int a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.setMaxRows"); }
        public void setEscapeProcessing(boolean a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.setEscapeProcessing"); }
        public int getQueryTimeout() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.getQueryTimeout"); }
        public void setQueryTimeout(int a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.setQueryTimeout"); }
        public void cancel() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.cancel"); }
        public java.sql.SQLWarning getWarnings() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.getWarnings"); }
        public void clearWarnings() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.clearWarnings"); }
        public void setCursorName(java.lang.String a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.setCursorName"); }
        public boolean execute(java.lang.String a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.execute"); }
        public java.sql.ResultSet getResultSet() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.getResultSet"); }
        public int getUpdateCount() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.getUpdateCount"); }
        public boolean getMoreResults() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.getMoreResults"); }
        public void setFetchDirection(int a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.setFetchDirection"); }
        public int getFetchDirection() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.getFetchDirection"); }
        public void setFetchSize(int a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.setFetchSize"); }
        public int getFetchSize() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.getFetchSize"); }
        public int getResultSetConcurrency() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.getResultSetConcurrency"); }
        public int getResultSetType() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.getResultSetType"); }
        public void addBatch(java.lang.String a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.addBatch"); }
        public void clearBatch() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.clearBatch"); }
        public int[] executeBatch() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.executeBatch"); }
        public java.sql.Connection getConnection() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.getConnection"); }
        public boolean getMoreResults(int a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.getMoreResults"); }
        public java.sql.ResultSet getGeneratedKeys() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.getGeneratedKeys"); }
        public int executeUpdate(java.lang.String a0, int a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.executeUpdate"); }
        public int executeUpdate(java.lang.String a0, int[] a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.executeUpdate"); }
        public int executeUpdate(java.lang.String a0, java.lang.String[] a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.executeUpdate"); }
        public boolean execute(java.lang.String a0, int a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.execute"); }
        public boolean execute(java.lang.String a0, int[] a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.execute"); }
        public boolean execute(java.lang.String a0, java.lang.String[] a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.execute"); }
        public int getResultSetHoldability() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.getResultSetHoldability"); }
        public boolean isClosed() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.isClosed"); }
        public void setPoolable(boolean a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.setPoolable"); }
        public boolean isPoolable() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.isPoolable"); }
        public void closeOnCompletion() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.closeOnCompletion"); }
        public boolean isCloseOnCompletion() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.isCloseOnCompletion"); }
        public <T> T unwrap(java.lang.Class<T> a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.unwrap"); }
        public boolean isWrapperFor(java.lang.Class<?> a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "PreparedStatement.isWrapperFor"); }
    }

    abstract static class StubResultSet implements java.sql.ResultSet {
        public boolean next() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.next"); }
        public void close() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.close"); }
        public boolean wasNull() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.wasNull"); }
        public java.lang.String getString(int a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.getString"); }
        public boolean getBoolean(int a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.getBoolean"); }
        public byte getByte(int a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.getByte"); }
        public short getShort(int a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.getShort"); }
        public int getInt(int a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.getInt"); }
        public long getLong(int a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.getLong"); }
        public float getFloat(int a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.getFloat"); }
        public double getDouble(int a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.getDouble"); }
        public java.math.BigDecimal getBigDecimal(int a0, int a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.getBigDecimal"); }
        public byte[] getBytes(int a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.getBytes"); }
        public java.sql.Date getDate(int a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.getDate"); }
        public java.sql.Time getTime(int a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.getTime"); }
        public java.sql.Timestamp getTimestamp(int a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.getTimestamp"); }
        public java.io.InputStream getAsciiStream(int a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.getAsciiStream"); }
        public java.io.InputStream getUnicodeStream(int a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.getUnicodeStream"); }
        public java.io.InputStream getBinaryStream(int a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.getBinaryStream"); }
        public java.lang.String getString(java.lang.String a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.getString"); }
        public boolean getBoolean(java.lang.String a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.getBoolean"); }
        public byte getByte(java.lang.String a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.getByte"); }
        public short getShort(java.lang.String a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.getShort"); }
        public int getInt(java.lang.String a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.getInt"); }
        public long getLong(java.lang.String a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.getLong"); }
        public float getFloat(java.lang.String a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.getFloat"); }
        public double getDouble(java.lang.String a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.getDouble"); }
        public java.math.BigDecimal getBigDecimal(java.lang.String a0, int a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.getBigDecimal"); }
        public byte[] getBytes(java.lang.String a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.getBytes"); }
        public java.sql.Date getDate(java.lang.String a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.getDate"); }
        public java.sql.Time getTime(java.lang.String a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.getTime"); }
        public java.sql.Timestamp getTimestamp(java.lang.String a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.getTimestamp"); }
        public java.io.InputStream getAsciiStream(java.lang.String a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.getAsciiStream"); }
        public java.io.InputStream getUnicodeStream(java.lang.String a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.getUnicodeStream"); }
        public java.io.InputStream getBinaryStream(java.lang.String a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.getBinaryStream"); }
        public java.sql.SQLWarning getWarnings() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.getWarnings"); }
        public void clearWarnings() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.clearWarnings"); }
        public java.lang.String getCursorName() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.getCursorName"); }
        public java.sql.ResultSetMetaData getMetaData() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.getMetaData"); }
        public java.lang.Object getObject(int a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.getObject"); }
        public java.lang.Object getObject(java.lang.String a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.getObject"); }
        public int findColumn(java.lang.String a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.findColumn"); }
        public java.io.Reader getCharacterStream(int a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.getCharacterStream"); }
        public java.io.Reader getCharacterStream(java.lang.String a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.getCharacterStream"); }
        public java.math.BigDecimal getBigDecimal(int a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.getBigDecimal"); }
        public java.math.BigDecimal getBigDecimal(java.lang.String a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.getBigDecimal"); }
        public boolean isBeforeFirst() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.isBeforeFirst"); }
        public boolean isAfterLast() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.isAfterLast"); }
        public boolean isFirst() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.isFirst"); }
        public boolean isLast() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.isLast"); }
        public void beforeFirst() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.beforeFirst"); }
        public void afterLast() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.afterLast"); }
        public boolean first() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.first"); }
        public boolean last() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.last"); }
        public int getRow() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.getRow"); }
        public boolean absolute(int a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.absolute"); }
        public boolean relative(int a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.relative"); }
        public boolean previous() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.previous"); }
        public void setFetchDirection(int a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.setFetchDirection"); }
        public int getFetchDirection() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.getFetchDirection"); }
        public void setFetchSize(int a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.setFetchSize"); }
        public int getFetchSize() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.getFetchSize"); }
        public int getType() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.getType"); }
        public int getConcurrency() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.getConcurrency"); }
        public boolean rowUpdated() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.rowUpdated"); }
        public boolean rowInserted() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.rowInserted"); }
        public boolean rowDeleted() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.rowDeleted"); }
        public void updateNull(int a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.updateNull"); }
        public void updateBoolean(int a0, boolean a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.updateBoolean"); }
        public void updateByte(int a0, byte a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.updateByte"); }
        public void updateShort(int a0, short a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.updateShort"); }
        public void updateInt(int a0, int a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.updateInt"); }
        public void updateLong(int a0, long a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.updateLong"); }
        public void updateFloat(int a0, float a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.updateFloat"); }
        public void updateDouble(int a0, double a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.updateDouble"); }
        public void updateBigDecimal(int a0, java.math.BigDecimal a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.updateBigDecimal"); }
        public void updateString(int a0, java.lang.String a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.updateString"); }
        public void updateBytes(int a0, byte[] a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.updateBytes"); }
        public void updateDate(int a0, java.sql.Date a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.updateDate"); }
        public void updateTime(int a0, java.sql.Time a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.updateTime"); }
        public void updateTimestamp(int a0, java.sql.Timestamp a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.updateTimestamp"); }
        public void updateAsciiStream(int a0, java.io.InputStream a1, int a2) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.updateAsciiStream"); }
        public void updateBinaryStream(int a0, java.io.InputStream a1, int a2) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.updateBinaryStream"); }
        public void updateCharacterStream(int a0, java.io.Reader a1, int a2) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.updateCharacterStream"); }
        public void updateObject(int a0, java.lang.Object a1, int a2) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.updateObject"); }
        public void updateObject(int a0, java.lang.Object a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.updateObject"); }
        public void updateNull(java.lang.String a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.updateNull"); }
        public void updateBoolean(java.lang.String a0, boolean a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.updateBoolean"); }
        public void updateByte(java.lang.String a0, byte a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.updateByte"); }
        public void updateShort(java.lang.String a0, short a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.updateShort"); }
        public void updateInt(java.lang.String a0, int a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.updateInt"); }
        public void updateLong(java.lang.String a0, long a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.updateLong"); }
        public void updateFloat(java.lang.String a0, float a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.updateFloat"); }
        public void updateDouble(java.lang.String a0, double a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.updateDouble"); }
        public void updateBigDecimal(java.lang.String a0, java.math.BigDecimal a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.updateBigDecimal"); }
        public void updateString(java.lang.String a0, java.lang.String a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.updateString"); }
        public void updateBytes(java.lang.String a0, byte[] a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.updateBytes"); }
        public void updateDate(java.lang.String a0, java.sql.Date a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.updateDate"); }
        public void updateTime(java.lang.String a0, java.sql.Time a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.updateTime"); }
        public void updateTimestamp(java.lang.String a0, java.sql.Timestamp a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.updateTimestamp"); }
        public void updateAsciiStream(java.lang.String a0, java.io.InputStream a1, int a2) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.updateAsciiStream"); }
        public void updateBinaryStream(java.lang.String a0, java.io.InputStream a1, int a2) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.updateBinaryStream"); }
        public void updateCharacterStream(java.lang.String a0, java.io.Reader a1, int a2) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.updateCharacterStream"); }
        public void updateObject(java.lang.String a0, java.lang.Object a1, int a2) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.updateObject"); }
        public void updateObject(java.lang.String a0, java.lang.Object a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.updateObject"); }
        public void insertRow() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.insertRow"); }
        public void updateRow() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.updateRow"); }
        public void deleteRow() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.deleteRow"); }
        public void refreshRow() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.refreshRow"); }
        public void cancelRowUpdates() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.cancelRowUpdates"); }
        public void moveToInsertRow() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.moveToInsertRow"); }
        public void moveToCurrentRow() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.moveToCurrentRow"); }
        public java.sql.Statement getStatement() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.getStatement"); }
        public java.lang.Object getObject(int a0, java.util.Map<java.lang.String, java.lang.Class<?>> a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.getObject"); }
        public java.sql.Ref getRef(int a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.getRef"); }
        public java.sql.Blob getBlob(int a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.getBlob"); }
        public java.sql.Clob getClob(int a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.getClob"); }
        public java.sql.Array getArray(int a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.getArray"); }
        public java.lang.Object getObject(java.lang.String a0, java.util.Map<java.lang.String, java.lang.Class<?>> a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.getObject"); }
        public java.sql.Ref getRef(java.lang.String a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.getRef"); }
        public java.sql.Blob getBlob(java.lang.String a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.getBlob"); }
        public java.sql.Clob getClob(java.lang.String a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.getClob"); }
        public java.sql.Array getArray(java.lang.String a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.getArray"); }
        public java.sql.Date getDate(int a0, java.util.Calendar a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.getDate"); }
        public java.sql.Date getDate(java.lang.String a0, java.util.Calendar a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.getDate"); }
        public java.sql.Time getTime(int a0, java.util.Calendar a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.getTime"); }
        public java.sql.Time getTime(java.lang.String a0, java.util.Calendar a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.getTime"); }
        public java.sql.Timestamp getTimestamp(int a0, java.util.Calendar a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.getTimestamp"); }
        public java.sql.Timestamp getTimestamp(java.lang.String a0, java.util.Calendar a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.getTimestamp"); }
        public java.net.URL getURL(int a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.getURL"); }
        public java.net.URL getURL(java.lang.String a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.getURL"); }
        public void updateRef(int a0, java.sql.Ref a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.updateRef"); }
        public void updateRef(java.lang.String a0, java.sql.Ref a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.updateRef"); }
        public void updateBlob(int a0, java.sql.Blob a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.updateBlob"); }
        public void updateBlob(java.lang.String a0, java.sql.Blob a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.updateBlob"); }
        public void updateClob(int a0, java.sql.Clob a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.updateClob"); }
        public void updateClob(java.lang.String a0, java.sql.Clob a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.updateClob"); }
        public void updateArray(int a0, java.sql.Array a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.updateArray"); }
        public void updateArray(java.lang.String a0, java.sql.Array a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.updateArray"); }
        public java.sql.RowId getRowId(int a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.getRowId"); }
        public java.sql.RowId getRowId(java.lang.String a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.getRowId"); }
        public void updateRowId(int a0, java.sql.RowId a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.updateRowId"); }
        public void updateRowId(java.lang.String a0, java.sql.RowId a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.updateRowId"); }
        public int getHoldability() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.getHoldability"); }
        public boolean isClosed() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.isClosed"); }
        public void updateNString(int a0, java.lang.String a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.updateNString"); }
        public void updateNString(java.lang.String a0, java.lang.String a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.updateNString"); }
        public void updateNClob(int a0, java.sql.NClob a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.updateNClob"); }
        public void updateNClob(java.lang.String a0, java.sql.NClob a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.updateNClob"); }
        public java.sql.NClob getNClob(int a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.getNClob"); }
        public java.sql.NClob getNClob(java.lang.String a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.getNClob"); }
        public java.sql.SQLXML getSQLXML(int a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.getSQLXML"); }
        public java.sql.SQLXML getSQLXML(java.lang.String a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.getSQLXML"); }
        public void updateSQLXML(int a0, java.sql.SQLXML a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.updateSQLXML"); }
        public void updateSQLXML(java.lang.String a0, java.sql.SQLXML a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.updateSQLXML"); }
        public java.lang.String getNString(int a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.getNString"); }
        public java.lang.String getNString(java.lang.String a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.getNString"); }
        public java.io.Reader getNCharacterStream(int a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.getNCharacterStream"); }
        public java.io.Reader getNCharacterStream(java.lang.String a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.getNCharacterStream"); }
        public void updateNCharacterStream(int a0, java.io.Reader a1, long a2) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.updateNCharacterStream"); }
        public void updateNCharacterStream(java.lang.String a0, java.io.Reader a1, long a2) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.updateNCharacterStream"); }
        public void updateAsciiStream(int a0, java.io.InputStream a1, long a2) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.updateAsciiStream"); }
        public void updateBinaryStream(int a0, java.io.InputStream a1, long a2) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.updateBinaryStream"); }
        public void updateCharacterStream(int a0, java.io.Reader a1, long a2) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.updateCharacterStream"); }
        public void updateAsciiStream(java.lang.String a0, java.io.InputStream a1, long a2) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.updateAsciiStream"); }
        public void updateBinaryStream(java.lang.String a0, java.io.InputStream a1, long a2) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.updateBinaryStream"); }
        public void updateCharacterStream(java.lang.String a0, java.io.Reader a1, long a2) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.updateCharacterStream"); }
        public void updateBlob(int a0, java.io.InputStream a1, long a2) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.updateBlob"); }
        public void updateBlob(java.lang.String a0, java.io.InputStream a1, long a2) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.updateBlob"); }
        public void updateClob(int a0, java.io.Reader a1, long a2) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.updateClob"); }
        public void updateClob(java.lang.String a0, java.io.Reader a1, long a2) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.updateClob"); }
        public void updateNClob(int a0, java.io.Reader a1, long a2) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.updateNClob"); }
        public void updateNClob(java.lang.String a0, java.io.Reader a1, long a2) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.updateNClob"); }
        public void updateNCharacterStream(int a0, java.io.Reader a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.updateNCharacterStream"); }
        public void updateNCharacterStream(java.lang.String a0, java.io.Reader a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.updateNCharacterStream"); }
        public void updateAsciiStream(int a0, java.io.InputStream a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.updateAsciiStream"); }
        public void updateBinaryStream(int a0, java.io.InputStream a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.updateBinaryStream"); }
        public void updateCharacterStream(int a0, java.io.Reader a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.updateCharacterStream"); }
        public void updateAsciiStream(java.lang.String a0, java.io.InputStream a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.updateAsciiStream"); }
        public void updateBinaryStream(java.lang.String a0, java.io.InputStream a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.updateBinaryStream"); }
        public void updateCharacterStream(java.lang.String a0, java.io.Reader a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.updateCharacterStream"); }
        public void updateBlob(int a0, java.io.InputStream a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.updateBlob"); }
        public void updateBlob(java.lang.String a0, java.io.InputStream a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.updateBlob"); }
        public void updateClob(int a0, java.io.Reader a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.updateClob"); }
        public void updateClob(java.lang.String a0, java.io.Reader a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.updateClob"); }
        public void updateNClob(int a0, java.io.Reader a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.updateNClob"); }
        public void updateNClob(java.lang.String a0, java.io.Reader a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.updateNClob"); }
        public <T> T getObject(int a0, java.lang.Class<T> a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.getObject"); }
        public <T> T getObject(java.lang.String a0, java.lang.Class<T> a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.getObject"); }
        public <T> T unwrap(java.lang.Class<T> a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.unwrap"); }
        public boolean isWrapperFor(java.lang.Class<?> a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSet.isWrapperFor"); }
    }

    abstract static class StubResultSetMetaData implements java.sql.ResultSetMetaData {
        public int getColumnCount() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSetMetaData.getColumnCount"); }
        public boolean isAutoIncrement(int a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSetMetaData.isAutoIncrement"); }
        public boolean isCaseSensitive(int a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSetMetaData.isCaseSensitive"); }
        public boolean isSearchable(int a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSetMetaData.isSearchable"); }
        public boolean isCurrency(int a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSetMetaData.isCurrency"); }
        public int isNullable(int a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSetMetaData.isNullable"); }
        public boolean isSigned(int a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSetMetaData.isSigned"); }
        public int getColumnDisplaySize(int a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSetMetaData.getColumnDisplaySize"); }
        public java.lang.String getColumnLabel(int a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSetMetaData.getColumnLabel"); }
        public java.lang.String getColumnName(int a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSetMetaData.getColumnName"); }
        public java.lang.String getSchemaName(int a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSetMetaData.getSchemaName"); }
        public int getPrecision(int a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSetMetaData.getPrecision"); }
        public int getScale(int a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSetMetaData.getScale"); }
        public java.lang.String getTableName(int a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSetMetaData.getTableName"); }
        public java.lang.String getCatalogName(int a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSetMetaData.getCatalogName"); }
        public int getColumnType(int a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSetMetaData.getColumnType"); }
        public java.lang.String getColumnTypeName(int a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSetMetaData.getColumnTypeName"); }
        public boolean isReadOnly(int a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSetMetaData.isReadOnly"); }
        public boolean isWritable(int a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSetMetaData.isWritable"); }
        public boolean isDefinitelyWritable(int a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSetMetaData.isDefinitelyWritable"); }
        public java.lang.String getColumnClassName(int a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSetMetaData.getColumnClassName"); }
        public <T> T unwrap(java.lang.Class<T> a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSetMetaData.unwrap"); }
        public boolean isWrapperFor(java.lang.Class<?> a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ResultSetMetaData.isWrapperFor"); }
    }

    abstract static class StubParameterMetaData implements java.sql.ParameterMetaData {
        public int getParameterCount() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ParameterMetaData.getParameterCount"); }
        public int isNullable(int a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ParameterMetaData.isNullable"); }
        public boolean isSigned(int a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ParameterMetaData.isSigned"); }
        public int getPrecision(int a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ParameterMetaData.getPrecision"); }
        public int getScale(int a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ParameterMetaData.getScale"); }
        public int getParameterType(int a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ParameterMetaData.getParameterType"); }
        public java.lang.String getParameterTypeName(int a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ParameterMetaData.getParameterTypeName"); }
        public java.lang.String getParameterClassName(int a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ParameterMetaData.getParameterClassName"); }
        public int getParameterMode(int a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ParameterMetaData.getParameterMode"); }
        public <T> T unwrap(java.lang.Class<T> a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ParameterMetaData.unwrap"); }
        public boolean isWrapperFor(java.lang.Class<?> a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "ParameterMetaData.isWrapperFor"); }
    }

    abstract static class StubDatabaseMetaData implements java.sql.DatabaseMetaData {
        public boolean allProceduresAreCallable() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.allProceduresAreCallable"); }
        public boolean allTablesAreSelectable() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.allTablesAreSelectable"); }
        public java.lang.String getURL() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.getURL"); }
        public java.lang.String getUserName() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.getUserName"); }
        public boolean isReadOnly() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.isReadOnly"); }
        public boolean nullsAreSortedHigh() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.nullsAreSortedHigh"); }
        public boolean nullsAreSortedLow() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.nullsAreSortedLow"); }
        public boolean nullsAreSortedAtStart() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.nullsAreSortedAtStart"); }
        public boolean nullsAreSortedAtEnd() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.nullsAreSortedAtEnd"); }
        public java.lang.String getDatabaseProductName() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.getDatabaseProductName"); }
        public java.lang.String getDatabaseProductVersion() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.getDatabaseProductVersion"); }
        public java.lang.String getDriverName() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.getDriverName"); }
        public java.lang.String getDriverVersion() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.getDriverVersion"); }
        public int getDriverMajorVersion() { throw new UnsupportedOperationException(NOPE + "DatabaseMetaData.getDriverMajorVersion"); }
        public int getDriverMinorVersion() { throw new UnsupportedOperationException(NOPE + "DatabaseMetaData.getDriverMinorVersion"); }
        public boolean usesLocalFiles() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.usesLocalFiles"); }
        public boolean usesLocalFilePerTable() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.usesLocalFilePerTable"); }
        public boolean supportsMixedCaseIdentifiers() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.supportsMixedCaseIdentifiers"); }
        public boolean storesUpperCaseIdentifiers() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.storesUpperCaseIdentifiers"); }
        public boolean storesLowerCaseIdentifiers() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.storesLowerCaseIdentifiers"); }
        public boolean storesMixedCaseIdentifiers() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.storesMixedCaseIdentifiers"); }
        public boolean supportsMixedCaseQuotedIdentifiers() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.supportsMixedCaseQuotedIdentifiers"); }
        public boolean storesUpperCaseQuotedIdentifiers() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.storesUpperCaseQuotedIdentifiers"); }
        public boolean storesLowerCaseQuotedIdentifiers() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.storesLowerCaseQuotedIdentifiers"); }
        public boolean storesMixedCaseQuotedIdentifiers() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.storesMixedCaseQuotedIdentifiers"); }
        public java.lang.String getIdentifierQuoteString() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.getIdentifierQuoteString"); }
        public java.lang.String getSQLKeywords() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.getSQLKeywords"); }
        public java.lang.String getNumericFunctions() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.getNumericFunctions"); }
        public java.lang.String getStringFunctions() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.getStringFunctions"); }
        public java.lang.String getSystemFunctions() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.getSystemFunctions"); }
        public java.lang.String getTimeDateFunctions() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.getTimeDateFunctions"); }
        public java.lang.String getSearchStringEscape() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.getSearchStringEscape"); }
        public java.lang.String getExtraNameCharacters() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.getExtraNameCharacters"); }
        public boolean supportsAlterTableWithAddColumn() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.supportsAlterTableWithAddColumn"); }
        public boolean supportsAlterTableWithDropColumn() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.supportsAlterTableWithDropColumn"); }
        public boolean supportsColumnAliasing() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.supportsColumnAliasing"); }
        public boolean nullPlusNonNullIsNull() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.nullPlusNonNullIsNull"); }
        public boolean supportsConvert() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.supportsConvert"); }
        public boolean supportsConvert(int a0, int a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.supportsConvert"); }
        public boolean supportsTableCorrelationNames() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.supportsTableCorrelationNames"); }
        public boolean supportsDifferentTableCorrelationNames() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.supportsDifferentTableCorrelationNames"); }
        public boolean supportsExpressionsInOrderBy() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.supportsExpressionsInOrderBy"); }
        public boolean supportsOrderByUnrelated() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.supportsOrderByUnrelated"); }
        public boolean supportsGroupBy() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.supportsGroupBy"); }
        public boolean supportsGroupByUnrelated() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.supportsGroupByUnrelated"); }
        public boolean supportsGroupByBeyondSelect() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.supportsGroupByBeyondSelect"); }
        public boolean supportsLikeEscapeClause() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.supportsLikeEscapeClause"); }
        public boolean supportsMultipleResultSets() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.supportsMultipleResultSets"); }
        public boolean supportsMultipleTransactions() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.supportsMultipleTransactions"); }
        public boolean supportsNonNullableColumns() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.supportsNonNullableColumns"); }
        public boolean supportsMinimumSQLGrammar() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.supportsMinimumSQLGrammar"); }
        public boolean supportsCoreSQLGrammar() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.supportsCoreSQLGrammar"); }
        public boolean supportsExtendedSQLGrammar() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.supportsExtendedSQLGrammar"); }
        public boolean supportsANSI92EntryLevelSQL() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.supportsANSI92EntryLevelSQL"); }
        public boolean supportsANSI92IntermediateSQL() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.supportsANSI92IntermediateSQL"); }
        public boolean supportsANSI92FullSQL() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.supportsANSI92FullSQL"); }
        public boolean supportsIntegrityEnhancementFacility() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.supportsIntegrityEnhancementFacility"); }
        public boolean supportsOuterJoins() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.supportsOuterJoins"); }
        public boolean supportsFullOuterJoins() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.supportsFullOuterJoins"); }
        public boolean supportsLimitedOuterJoins() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.supportsLimitedOuterJoins"); }
        public java.lang.String getSchemaTerm() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.getSchemaTerm"); }
        public java.lang.String getProcedureTerm() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.getProcedureTerm"); }
        public java.lang.String getCatalogTerm() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.getCatalogTerm"); }
        public boolean isCatalogAtStart() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.isCatalogAtStart"); }
        public java.lang.String getCatalogSeparator() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.getCatalogSeparator"); }
        public boolean supportsSchemasInDataManipulation() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.supportsSchemasInDataManipulation"); }
        public boolean supportsSchemasInProcedureCalls() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.supportsSchemasInProcedureCalls"); }
        public boolean supportsSchemasInTableDefinitions() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.supportsSchemasInTableDefinitions"); }
        public boolean supportsSchemasInIndexDefinitions() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.supportsSchemasInIndexDefinitions"); }
        public boolean supportsSchemasInPrivilegeDefinitions() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.supportsSchemasInPrivilegeDefinitions"); }
        public boolean supportsCatalogsInDataManipulation() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.supportsCatalogsInDataManipulation"); }
        public boolean supportsCatalogsInProcedureCalls() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.supportsCatalogsInProcedureCalls"); }
        public boolean supportsCatalogsInTableDefinitions() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.supportsCatalogsInTableDefinitions"); }
        public boolean supportsCatalogsInIndexDefinitions() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.supportsCatalogsInIndexDefinitions"); }
        public boolean supportsCatalogsInPrivilegeDefinitions() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.supportsCatalogsInPrivilegeDefinitions"); }
        public boolean supportsPositionedDelete() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.supportsPositionedDelete"); }
        public boolean supportsPositionedUpdate() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.supportsPositionedUpdate"); }
        public boolean supportsSelectForUpdate() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.supportsSelectForUpdate"); }
        public boolean supportsStoredProcedures() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.supportsStoredProcedures"); }
        public boolean supportsSubqueriesInComparisons() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.supportsSubqueriesInComparisons"); }
        public boolean supportsSubqueriesInExists() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.supportsSubqueriesInExists"); }
        public boolean supportsSubqueriesInIns() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.supportsSubqueriesInIns"); }
        public boolean supportsSubqueriesInQuantifieds() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.supportsSubqueriesInQuantifieds"); }
        public boolean supportsCorrelatedSubqueries() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.supportsCorrelatedSubqueries"); }
        public boolean supportsUnion() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.supportsUnion"); }
        public boolean supportsUnionAll() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.supportsUnionAll"); }
        public boolean supportsOpenCursorsAcrossCommit() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.supportsOpenCursorsAcrossCommit"); }
        public boolean supportsOpenCursorsAcrossRollback() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.supportsOpenCursorsAcrossRollback"); }
        public boolean supportsOpenStatementsAcrossCommit() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.supportsOpenStatementsAcrossCommit"); }
        public boolean supportsOpenStatementsAcrossRollback() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.supportsOpenStatementsAcrossRollback"); }
        public int getMaxBinaryLiteralLength() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.getMaxBinaryLiteralLength"); }
        public int getMaxCharLiteralLength() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.getMaxCharLiteralLength"); }
        public int getMaxColumnNameLength() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.getMaxColumnNameLength"); }
        public int getMaxColumnsInGroupBy() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.getMaxColumnsInGroupBy"); }
        public int getMaxColumnsInIndex() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.getMaxColumnsInIndex"); }
        public int getMaxColumnsInOrderBy() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.getMaxColumnsInOrderBy"); }
        public int getMaxColumnsInSelect() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.getMaxColumnsInSelect"); }
        public int getMaxColumnsInTable() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.getMaxColumnsInTable"); }
        public int getMaxConnections() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.getMaxConnections"); }
        public int getMaxCursorNameLength() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.getMaxCursorNameLength"); }
        public int getMaxIndexLength() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.getMaxIndexLength"); }
        public int getMaxSchemaNameLength() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.getMaxSchemaNameLength"); }
        public int getMaxProcedureNameLength() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.getMaxProcedureNameLength"); }
        public int getMaxCatalogNameLength() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.getMaxCatalogNameLength"); }
        public int getMaxRowSize() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.getMaxRowSize"); }
        public boolean doesMaxRowSizeIncludeBlobs() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.doesMaxRowSizeIncludeBlobs"); }
        public int getMaxStatementLength() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.getMaxStatementLength"); }
        public int getMaxStatements() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.getMaxStatements"); }
        public int getMaxTableNameLength() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.getMaxTableNameLength"); }
        public int getMaxTablesInSelect() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.getMaxTablesInSelect"); }
        public int getMaxUserNameLength() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.getMaxUserNameLength"); }
        public int getDefaultTransactionIsolation() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.getDefaultTransactionIsolation"); }
        public boolean supportsTransactions() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.supportsTransactions"); }
        public boolean supportsTransactionIsolationLevel(int a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.supportsTransactionIsolationLevel"); }
        public boolean supportsDataDefinitionAndDataManipulationTransactions() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.supportsDataDefinitionAndDataManipulationTransactions"); }
        public boolean supportsDataManipulationTransactionsOnly() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.supportsDataManipulationTransactionsOnly"); }
        public boolean dataDefinitionCausesTransactionCommit() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.dataDefinitionCausesTransactionCommit"); }
        public boolean dataDefinitionIgnoredInTransactions() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.dataDefinitionIgnoredInTransactions"); }
        public java.sql.ResultSet getProcedures(java.lang.String a0, java.lang.String a1, java.lang.String a2) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.getProcedures"); }
        public java.sql.ResultSet getProcedureColumns(java.lang.String a0, java.lang.String a1, java.lang.String a2, java.lang.String a3) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.getProcedureColumns"); }
        public java.sql.ResultSet getTables(java.lang.String a0, java.lang.String a1, java.lang.String a2, java.lang.String[] a3) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.getTables"); }
        public java.sql.ResultSet getSchemas() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.getSchemas"); }
        public java.sql.ResultSet getCatalogs() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.getCatalogs"); }
        public java.sql.ResultSet getTableTypes() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.getTableTypes"); }
        public java.sql.ResultSet getColumns(java.lang.String a0, java.lang.String a1, java.lang.String a2, java.lang.String a3) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.getColumns"); }
        public java.sql.ResultSet getColumnPrivileges(java.lang.String a0, java.lang.String a1, java.lang.String a2, java.lang.String a3) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.getColumnPrivileges"); }
        public java.sql.ResultSet getTablePrivileges(java.lang.String a0, java.lang.String a1, java.lang.String a2) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.getTablePrivileges"); }
        public java.sql.ResultSet getBestRowIdentifier(java.lang.String a0, java.lang.String a1, java.lang.String a2, int a3, boolean a4) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.getBestRowIdentifier"); }
        public java.sql.ResultSet getVersionColumns(java.lang.String a0, java.lang.String a1, java.lang.String a2) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.getVersionColumns"); }
        public java.sql.ResultSet getPrimaryKeys(java.lang.String a0, java.lang.String a1, java.lang.String a2) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.getPrimaryKeys"); }
        public java.sql.ResultSet getImportedKeys(java.lang.String a0, java.lang.String a1, java.lang.String a2) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.getImportedKeys"); }
        public java.sql.ResultSet getExportedKeys(java.lang.String a0, java.lang.String a1, java.lang.String a2) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.getExportedKeys"); }
        public java.sql.ResultSet getCrossReference(java.lang.String a0, java.lang.String a1, java.lang.String a2, java.lang.String a3, java.lang.String a4, java.lang.String a5) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.getCrossReference"); }
        public java.sql.ResultSet getTypeInfo() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.getTypeInfo"); }
        public java.sql.ResultSet getIndexInfo(java.lang.String a0, java.lang.String a1, java.lang.String a2, boolean a3, boolean a4) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.getIndexInfo"); }
        public boolean supportsResultSetType(int a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.supportsResultSetType"); }
        public boolean supportsResultSetConcurrency(int a0, int a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.supportsResultSetConcurrency"); }
        public boolean ownUpdatesAreVisible(int a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.ownUpdatesAreVisible"); }
        public boolean ownDeletesAreVisible(int a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.ownDeletesAreVisible"); }
        public boolean ownInsertsAreVisible(int a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.ownInsertsAreVisible"); }
        public boolean othersUpdatesAreVisible(int a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.othersUpdatesAreVisible"); }
        public boolean othersDeletesAreVisible(int a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.othersDeletesAreVisible"); }
        public boolean othersInsertsAreVisible(int a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.othersInsertsAreVisible"); }
        public boolean updatesAreDetected(int a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.updatesAreDetected"); }
        public boolean deletesAreDetected(int a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.deletesAreDetected"); }
        public boolean insertsAreDetected(int a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.insertsAreDetected"); }
        public boolean supportsBatchUpdates() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.supportsBatchUpdates"); }
        public java.sql.ResultSet getUDTs(java.lang.String a0, java.lang.String a1, java.lang.String a2, int[] a3) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.getUDTs"); }
        public java.sql.Connection getConnection() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.getConnection"); }
        public boolean supportsSavepoints() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.supportsSavepoints"); }
        public boolean supportsNamedParameters() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.supportsNamedParameters"); }
        public boolean supportsMultipleOpenResults() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.supportsMultipleOpenResults"); }
        public boolean supportsGetGeneratedKeys() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.supportsGetGeneratedKeys"); }
        public java.sql.ResultSet getSuperTypes(java.lang.String a0, java.lang.String a1, java.lang.String a2) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.getSuperTypes"); }
        public java.sql.ResultSet getSuperTables(java.lang.String a0, java.lang.String a1, java.lang.String a2) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.getSuperTables"); }
        public java.sql.ResultSet getAttributes(java.lang.String a0, java.lang.String a1, java.lang.String a2, java.lang.String a3) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.getAttributes"); }
        public boolean supportsResultSetHoldability(int a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.supportsResultSetHoldability"); }
        public int getResultSetHoldability() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.getResultSetHoldability"); }
        public int getDatabaseMajorVersion() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.getDatabaseMajorVersion"); }
        public int getDatabaseMinorVersion() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.getDatabaseMinorVersion"); }
        public int getJDBCMajorVersion() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.getJDBCMajorVersion"); }
        public int getJDBCMinorVersion() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.getJDBCMinorVersion"); }
        public int getSQLStateType() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.getSQLStateType"); }
        public boolean locatorsUpdateCopy() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.locatorsUpdateCopy"); }
        public boolean supportsStatementPooling() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.supportsStatementPooling"); }
        public java.sql.RowIdLifetime getRowIdLifetime() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.getRowIdLifetime"); }
        public java.sql.ResultSet getSchemas(java.lang.String a0, java.lang.String a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.getSchemas"); }
        public boolean supportsStoredFunctionsUsingCallSyntax() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.supportsStoredFunctionsUsingCallSyntax"); }
        public boolean autoCommitFailureClosesAllResultSets() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.autoCommitFailureClosesAllResultSets"); }
        public java.sql.ResultSet getClientInfoProperties() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.getClientInfoProperties"); }
        public java.sql.ResultSet getFunctions(java.lang.String a0, java.lang.String a1, java.lang.String a2) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.getFunctions"); }
        public java.sql.ResultSet getFunctionColumns(java.lang.String a0, java.lang.String a1, java.lang.String a2, java.lang.String a3) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.getFunctionColumns"); }
        public java.sql.ResultSet getPseudoColumns(java.lang.String a0, java.lang.String a1, java.lang.String a2, java.lang.String a3) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.getPseudoColumns"); }
        public boolean generatedKeyAlwaysReturned() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.generatedKeyAlwaysReturned"); }
        public <T> T unwrap(java.lang.Class<T> a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.unwrap"); }
        public boolean isWrapperFor(java.lang.Class<?> a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "DatabaseMetaData.isWrapperFor"); }
    }

    abstract static class StubArray implements java.sql.Array {
        public java.lang.String getBaseTypeName() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Array.getBaseTypeName"); }
        public int getBaseType() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Array.getBaseType"); }
        public java.lang.Object getArray() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Array.getArray"); }
        public java.lang.Object getArray(java.util.Map<java.lang.String, java.lang.Class<?>> a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Array.getArray"); }
        public java.lang.Object getArray(long a0, int a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Array.getArray"); }
        public java.lang.Object getArray(long a0, int a1, java.util.Map<java.lang.String, java.lang.Class<?>> a2) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Array.getArray"); }
        public java.sql.ResultSet getResultSet() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Array.getResultSet"); }
        public java.sql.ResultSet getResultSet(java.util.Map<java.lang.String, java.lang.Class<?>> a0) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Array.getResultSet"); }
        public java.sql.ResultSet getResultSet(long a0, int a1) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Array.getResultSet"); }
        public java.sql.ResultSet getResultSet(long a0, int a1, java.util.Map<java.lang.String, java.lang.Class<?>> a2) throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Array.getResultSet"); }
        public void free() throws java.sql.SQLException { throw new java.sql.SQLFeatureNotSupportedException(NOPE + "Array.free"); }
    }

}
