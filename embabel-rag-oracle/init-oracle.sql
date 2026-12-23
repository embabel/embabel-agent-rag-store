-- Executed as SYS by gvenzl/oracle-free after APP_USER is created.
WHENEVER SQLERROR EXIT SQL.SQLCODE
ALTER SESSION SET CONTAINER = FREEPDB1;
-- createAppUser already grants CREATE SESSION, RESOURCE and tablespace quota.
-- Slim images support the basic vector demo without Oracle Text or its role.
DECLARE
    text_index_types NUMBER;
BEGIN
    SELECT COUNT(*) INTO text_index_types FROM ALL_INDEXTYPES
        WHERE OWNER = 'CTXSYS' AND INDEXTYPE_NAME = 'CONTEXT';
    IF text_index_types > 0 THEN
        EXECUTE IMMEDIATE 'GRANT CTXAPP TO embabel';
    END IF;
END;
/
-- OracleStore.provision() creates the table and the indexes enabled for that store.
