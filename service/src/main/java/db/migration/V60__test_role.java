package db.migration;

import java.sql.*;
import java.util.*;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

/** V6 declared the role check inline, so H2 named it; find it by its column instead of guessing the name. */
public class V60__test_role extends BaseJavaMigration {
  @Override public Integer getChecksum(){return 60001;}
  @Override public void migrate(Context context)throws Exception{
    Connection db=context.getConnection();var names=new ArrayList<String>();
    try(var query=db.prepareStatement("""
      SELECT c.CONSTRAINT_NAME,c.CHECK_CLAUSE FROM INFORMATION_SCHEMA.CHECK_CONSTRAINTS c
      JOIN INFORMATION_SCHEMA.TABLE_CONSTRAINTS t ON t.CONSTRAINT_SCHEMA=c.CONSTRAINT_SCHEMA AND t.CONSTRAINT_NAME=c.CONSTRAINT_NAME
      WHERE t.TABLE_SCHEMA='PUBLIC' AND t.TABLE_NAME='APP_USER'
      """);var rows=query.executeQuery()){
      while(rows.next())if(rows.getString(2).contains("\"ROLE\"")&&!rows.getString(1).equals("CK_APP_USER_ROLE"))names.add(rows.getString(1));
    }
    if(names.size()!=1)throw new SQLException("Expected exactly one app_user role constraint");
    try(var sql=db.createStatement()){
      sql.execute("ALTER TABLE app_user ADD CONSTRAINT IF NOT EXISTS ck_app_user_role CHECK(role IN ('ADMIN','USER','TEST'))");
      sql.execute("ALTER TABLE app_user DROP CONSTRAINT \""+names.getFirst().replace("\"","\"\"")+"\"");
    }
  }
}