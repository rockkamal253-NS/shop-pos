package com.example.shoppos.sale;

import java.util.ArrayList;
import java.util.List;

/** Form backing object for returning items from a sale. */
public class SaleReturnForm {

    private Long version;
    private String reason = "";
    private List<Line> lines = new ArrayList<>();

    public Long getVersion() {
        return version;
    }

    public void setVersion(Long version) {
        this.version = version;
    }

    public String getReason() {
        return reason;
    }

    public void setReason(String reason) {
        this.reason = reason;
    }

    public List<Line> getLines() {
        return lines;
    }

    public void setLines(List<Line> lines) {
        this.lines = lines == null ? new ArrayList<>() : lines;
    }

    public static class Line {
        private Long saleItemId;
        private Integer quantity;
        private boolean restock = true;

        public Long getSaleItemId() {
            return saleItemId;
        }

        public void setSaleItemId(Long saleItemId) {
            this.saleItemId = saleItemId;
        }

        public Integer getQuantity() {
            return quantity;
        }

        public void setQuantity(Integer quantity) {
            this.quantity = quantity;
        }

        public boolean isRestock() {
            return restock;
        }

        public void setRestock(boolean restock) {
            this.restock = restock;
        }
    }
}
