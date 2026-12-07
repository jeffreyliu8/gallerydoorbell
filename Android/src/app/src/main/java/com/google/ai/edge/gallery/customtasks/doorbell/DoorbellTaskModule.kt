/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.google.ai.edge.gallery.customtasks.doorbell

import android.content.Context
import androidx.room.Room
import com.google.ai.edge.gallery.customtasks.common.CustomTask
import com.google.ai.edge.gallery.customtasks.doorbell.data.DoorbellDatabase
import com.google.ai.edge.gallery.customtasks.doorbell.data.DoorbellEventDao
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dagger.multibindings.IntoSet
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
internal object DoorbellTaskModule {
  @Provides
  @IntoSet
  fun provideDoorbellTask(@ApplicationContext context: Context): CustomTask = DoorbellTask(context)

  @Provides
  @Singleton
  fun provideDoorbellDatabase(@ApplicationContext context: Context): DoorbellDatabase =
    Room.databaseBuilder(context, DoorbellDatabase::class.java, "doorbell_events.db").build()

  @Provides
  fun provideDoorbellEventDao(database: DoorbellDatabase): DoorbellEventDao = database.events()
}
