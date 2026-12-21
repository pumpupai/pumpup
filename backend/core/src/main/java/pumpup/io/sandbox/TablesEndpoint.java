package pumpup.io.sandbox;

import module java.base;
import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Service;

import pumpup.domain.data.TableService;
import pumpup.domain.data.TableService.RowCap;
import pumpup.io.rpc.dto.CommonDto.Unit;
import pumpup.io.sandbox.SandboxDto.AggregateReq;
import pumpup.io.sandbox.SandboxDto.BulkRowsReq;
import pumpup.io.sandbox.SandboxDto.BulkUpdateReq;
import pumpup.io.sandbox.SandboxDto.CountResp;
import pumpup.io.sandbox.SandboxDto.DeleteRowReq;
import pumpup.io.sandbox.SandboxDto.FindReq;
import pumpup.io.sandbox.SandboxDto.RowResultsResp;
import pumpup.io.sandbox.SandboxDto.RowsResp;
import com.pumpup.jrpc.api.Mutation;
import com.pumpup.jrpc.api.Query;
import com.pumpup.jrpc.api.RpcBean;
import com.pumpup.jrpc.api.RpcEndpoint;

/// `tables.*` — the project's tables for Python in the sandbox: reads of up to [TableService#SANDBOX_MAX_ROWS] rows
/// and bulk writes, with the checks of the agent's row tools.
@Service
@RpcEndpoint(prefix = "tables", surface = "sandbox")
@RequiredArgsConstructor
public class TablesEndpoint implements RpcBean {

  private final TableService tableService;
  private final SandboxAccess access;

  /// `tables.find` — the data of the rows that match a filter, sorted and limited, whole or only the named fields.
  @Query
  public RowsResp find(FindReq in) {
    var table = access.findTable(in.table());
    var rows = tableService.findRows(table, in.filter(), in.sort(), in.fields(), in.limit(), RowCap.SANDBOX);
    return new RowsResp(rows);
  }

  /// `tables.aggregate` — the documents an aggregation pipeline makes of the table's rows.
  @Query
  public RowsResp aggregate(AggregateReq in) {
    var table = access.findTable(in.table());
    var rows = tableService.aggregateRows(table, in.pipeline(), RowCap.SANDBOX);
    return new RowsResp(rows);
  }

  /// `tables.insertRows` — new rows, all or none.
  @Mutation
  public CountResp insertRows(BulkRowsReq in) {
    access.findWritableRun();
    var table = access.findTable(in.table());
    return new CountResp(tableService.insertRows(table, in.rows()));
  }

  /// `tables.upsertRows` — new rows, or the whole data of the rows with their keys, all or none.
  @Mutation
  public CountResp upsertRows(BulkRowsReq in) {
    access.findWritableRun();
    var table = access.findTable(in.table());
    return new CountResp(tableService.upsertRows(table, in.rows()));
  }

  /// `tables.updateRows` — one atomic patch per row key, all or none.
  @Mutation
  public RowResultsResp updateRows(BulkUpdateReq in) {
    access.findWritableRun();
    var table = access.findTable(in.table());
    return new RowResultsResp(tableService.updateRows(table, in.patches()));
  }

  /// `tables.deleteRow` — one row by its key.
  @Mutation
  public Unit deleteRow(DeleteRowReq in) {
    access.findWritableRun();
    var table = access.findTable(in.table());
    tableService.deleteRow(table, in.key());
    return new Unit();
  }
}
