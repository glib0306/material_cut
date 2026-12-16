package com.smartcut.app;

import com.smartcut.core.Shape;
import com.smartcut.data.Records.MaterialRec;
import com.smartcut.data.Records.PartRec;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

/** Paste-CSV entry with the optional shape columns. */
public class PartsCsvTest {
    @Test
    public void shapeColumnsAreOptional() {
        MaterialRec m = new MaterialRec();
        m.id = "m1";
        m.name = "Plywood";
        m.kind = "2d";
        List<PartRec> rows = PartsFragment.parseCsv("A,Plain,600,400,2\nB,Tri,600,400,1,right triangle\nC,Trap,800,300,1,trapezoid,top=400;offset=200",
                m, new Fmt("mm"));
        assertEquals(3, rows.size());
        assertNull(rows.get(0).shape);
        assertEquals(Shape.TRIANGLE, rows.get(1).shape.type);
        assertEquals(Shape.TRAPEZOID, rows.get(2).shape.type);
        assertEquals(400, rows.get(2).shape.top, 1e-9);
        assertEquals(200, rows.get(2).shape.offset, 1e-9);
    }
}
