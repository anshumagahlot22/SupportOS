package com.supportos.ticket.domain;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.domain.Specification;

import java.util.List;

/** Custom queries on tickets that Spring Data can't derive. */
public interface TicketQueries {

    /** The page's rows plus one more if it exists, sorted as the pageable says, with no count query. */
    List<Ticket> findPagePlusOne(Specification<Ticket> spec, Pageable pageable);
}
