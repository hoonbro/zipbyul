package com.jipbyul.api.retention.application.port.out;

import com.jipbyul.api.retention.application.api.RetentionResult;

public interface RetentionStore { RetentionResult deleteEligible(int batchSize); }
