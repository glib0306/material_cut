package com.smartcut.data;

import com.smartcut.core.Plan;
import com.smartcut.core.PlanMetrics;
import com.smartcut.core.Problem;
import com.smartcut.core.SolverSettings;

import java.util.ArrayList;
import java.util.List;

/** Database records (desktop src/shared/model.ts). */
public final class Records {
    private Records() {}

    public static final class MaterialRec {
        public String id, name, kind, note;
        public Double thickness;
        public boolean hasGrain;
        /** 1D only: profile height (mm) across which mitre cuts run; null = not set. */
        public Double profileHeight;

        public String describe() {
            return name + " · " + ("1d".equals(kind) ? "Bar (1D)" : "Sheet (2D)") + (thickness != null ? " · " + com.smartcut.core.Units.num(thickness) + " mm" : "")
                    + (hasGrain ? " · grain" : "")
                    + ("1d".equals(kind) && profileHeight != null ? " · profile height " + com.smartcut.core.Units.num(profileHeight) + " mm" : "");
        }
    }

    public static final class StockRec {
        public String id, materialId, kind, label, currency, note;
        public double length;
        public Double width, unitPrice;
        public int quantity;
    }

    public static final class RemnantRec {
        public String id, materialId, kind, status, sourceStockId, sourceSolutionId, note, createdAt;
        public double length;
        public Double width;
        public int quantity;
    }

    public static final class ProjectRec {
        public String id, code, name, customer, status, note, createdAt, updatedAt;
        public int revision;
        public SolverSettings settings;
        // summary fields (listProjects only)
        public int partCount, pieceCount, solutionCount;
        public String approvedSolutionId;
    }

    public static final class PartRec {
        public String id, projectId, code, name, materialId, kind, note;
        public String rotation = "allowed";
        public double length;
        public Double width;
        public int quantity;
        public boolean followGrain;
        public long sort;
        /** Outline (2D) or mitre ends (1D); null = rectangle / square ends. */
        public com.smartcut.core.Shape shape;
    }

    public static final class SolutionRec {
        public String id, projectId, objective, label, status, approval, solverVersion, createdAt, approvedAt, producedAt;
        public int inputRevision;
        public PlanMetrics metrics;
        public List<Plan> plans = new ArrayList<>();
        public Problem inputSnapshot;
        public SolverSettings settings;
        public List<String> notes = new ArrayList<>();
        public boolean manualEdit;
        /** True when inputRevision equals the project's current revision. */
        public boolean current;

        public boolean isComplete() {
            return "complete".equals(status);
        }
    }

    public static final class EventRec {
        public String id, solutionId, projectId, action, detailJson, createdAt;
        public Integer quantity;
    }

    /** Optional production input: extra damaged stock per stock id, rejected parts per part id, note. */
    public static final class ProductionInput {
        public final java.util.Map<String, Integer> damagedStock = new java.util.LinkedHashMap<>();
        public final java.util.Map<String, Integer> rejectedParts = new java.util.LinkedHashMap<>();
        public String note;
    }

    public static final class ProductionResult {
        public SolutionRec solution;
        public String eventId;
        public int newRemnants;
    }
}
