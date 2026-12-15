-- Restrict the disposable Testcontainers user to application DDL and data access.
REVOKE ALL PRIVILEGES, GRANT OPTION FROM 'arc_test'@'%';
GRANT SELECT, INSERT, UPDATE, DELETE, CREATE, ALTER, INDEX ON arcfurnituretest.* TO 'arc_test'@'%';
