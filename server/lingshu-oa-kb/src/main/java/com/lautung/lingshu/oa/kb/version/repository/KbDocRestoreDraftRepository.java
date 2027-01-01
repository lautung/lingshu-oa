package com.lautung.lingshu.oa.kb.version.repository;

import com.baomidou.mybatisplus.spring.repository.CrudRepository;
import com.lautung.lingshu.oa.kb.version.mapper.KbDocRestoreDraftMapper;
import com.lautung.lingshu.oa.model.kb.KbDocRestoreDraft;
import org.springframework.stereotype.Repository;

@Repository
public class KbDocRestoreDraftRepository extends CrudRepository<KbDocRestoreDraftMapper, KbDocRestoreDraft> {
}
